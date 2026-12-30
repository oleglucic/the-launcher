package app.thelauncher.stream

import app.thelauncher.profile.Profiles
import android.content.Context
import androidx.compose.runtime.Immutable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** A title TorBox is getting ready because the user pressed Play and nothing could play at once. */
@Immutable
@Serializable
data class Preparing(
	val item: HeroItem,
	val season: Int? = null,
	val episode: Int? = null,
	/** Releases left to try, the current one first. */
	val hashes: List<String>,
	/** TorBox's number for the current one; null until it was accepted. */
	val torrent: Int? = null,
	val progress: Float = 0f,
	/** When [progress] last moved. */
	val movedAt: Long = 0,
	val ready: Boolean = false,
	/** Nothing worked. */
	val failed: Boolean = false,
	/** Home has said it's ready. */
	val told: Boolean = false,
) {
	val id: String get() = Title(item.id, season, episode).id
}

/**
 * Has TorBox download the best release, one per title, and moves to the next one when nothing
 * happens for 10 minutes. Checks every 15 s, only while something is being prepared; what's
 * running survives a restart of the TV.
 */
class Preparer(context: Context, private val torBox: TorBox, private val finder: StreamFinder) {
	private val file = Profiles.file(context, "preparing.json")
	private val format = ListSerializer(Preparing.serializer())
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
	private var job: Job? = null
	private val _items = MutableStateFlow(
		runCatching { Http.json.decodeFromString(format, file.readText()) }.getOrDefault(emptyList())
			.filter { System.currentTimeMillis() - it.movedAt < FORGET_MS },
	)
	val items: StateFlow<List<Preparing>> = _items.asStateFlow()

	fun of(id: String): Preparing? = _items.value.firstOrNull { it.id == id }

	fun prepare(item: HeroItem, title: Title, unprepared: List<Candidate>) {
		// "Ready" but not found any more (removed on torbox.app): start again.
		of(title.id)?.let { if (!it.failed && !it.ready) return resume() }
		val hashes = unprepared.mapNotNull { it.hash }.distinct().take(MAX_TRIES)
		if (hashes.isEmpty()) return
		Diagnostics.count("prepare_start")
		_items.update { list -> list.filter { it.id != title.id } + Preparing(item, title.season, title.episode, hashes, movedAt = System.currentTimeMillis()) }
		save()
		resume()
	}

	/** Carries on with what was running (also after a restart: called whenever Home comes back). */
	@Synchronized
	fun resume() {
		if (job?.isActive == true || !torBox.signedIn || _items.value.none { it.running }) return
		job = scope.launch {
			while (_items.value.any { it.running }) {
				_items.value.filter { it.running }.forEach { step(it) }
				delay(CHECK_MS)
			}
		}
	}

	fun told(id: String) = change(id) { it.copy(told = true) }

	/** Played, or no longer wanted. */
	fun remove(id: String) { _items.update { list -> list.filter { it.id != id } }; save() }

	fun clear() {
		job?.cancel()
		_items.value = emptyList()
		save()
	}

	private val Preparing.running get() = !ready && !failed

	private suspend fun step(p: Preparing) {
		val now = System.currentTimeMillis()
		try {
			val torrent = p.torrent
			if (torrent == null) {
				val id = torBox.prepare(p.hashes.first())
				return change(p.id) { it.copy(torrent = id, movedAt = now) }
			}
			val progress = torBox.progress(torrent)
			when {
				progress == null -> next(p, "gone")
				progress >= 1f -> {
					Diagnostics.count("prepare_ready")
					finder.forget()
					change(p.id) { it.copy(ready = true, progress = 1f, movedAt = now) }
				}
				progress > p.progress -> change(p.id) { it.copy(progress = progress, movedAt = now) }
				now - p.movedAt > STUCK_MS -> next(p, "stuck")
			}
		} catch (e: CancellationException) {
			throw e
		} catch (e: TorBoxException) {
			when {
				// The account is full or needs attention: another release won't help.
				LIMITS.any { it in e.code } || e.code == "SIGNED_OUT" || e.code == "BAD_TOKEN" -> { Diagnostics.count("prepare_failed:account"); change(p.id) { it.copy(failed = true) } }
				p.torrent == null || e.code == "ITEM_NOT_FOUND" -> next(p, "refused")
				else -> Unit // TorBox is briefly busy: ask again
			}
		} catch (e: Exception) {
			Unit // no internet for a moment
		}
	}

	private suspend fun next(p: Preparing, why: String) {
		Diagnostics.count("prepare_next:$why")
		p.torrent?.let { id ->
			try { torBox.drop(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { Unit }
		}
		val left = p.hashes.drop(1)
		if (left.isEmpty()) Diagnostics.count("prepare_failed:nothing_left")
		change(p.id) { if (left.isEmpty()) it.copy(failed = true) else it.copy(hashes = left, torrent = null, progress = 0f, movedAt = System.currentTimeMillis()) }
	}

	private fun change(id: String, how: (Preparing) -> Preparing) {
		_items.update { list -> list.map { if (it.id == id) how(it) else it } }
		save()
	}

	/** Until everything so far is on the storage. */
	internal suspend fun settle() = scope.launch { }.join()

	private fun save() {
		scope.launch {
			runCatching {
				val temp = File(file.path + ".new")
				temp.writeText(Http.json.encodeToString(format, _items.value))
				temp.renameTo(file)
			}
		}
	}

	private companion object {
		const val CHECK_MS = 15_000L
		const val STUCK_MS = 600_000L
		const val FORGET_MS = 3L * 24 * 60 * 60 * 1000
		const val MAX_TRIES = 5
		val LIMITS = listOf("LIMIT", "PLAN", "COOLDOWN", "NO_AUTH")
	}
}
