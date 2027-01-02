package app.thelauncher.progress

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import androidx.tvprovider.media.tv.TvContractCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber

@Immutable
data class ProgressItem(
	val key: String,
	val title: String,
	/** "S1 E8, 21 min left", "48 min left" or "Next up: S2 E5". */
	val subtitle: String?,
	/** 0..1 for started items; null for "next up" (no bar). */
	val progress: Float?,
	val artUri: String?,
	val intentUri: String?,
	val lastEngagement: Long,
	/** Published by Nuvio itself (with Simkl connected, other apps' rows are left out). */
	val fromNuvio: Boolean = false,
	/** An episode (its picture may be a still from it: blurred in spoiler-free mode). */
	val episode: Boolean = false,
	/** Simkl "next up" whose episode aired in the last week. */
	val newEpisode: Boolean = false,
	/** When that episode aired; 0: not known. */
	val airedAt: Long = 0,
)

/**
 * Continue watching from what Nuvio publishes to the TV system: its Watch Next entries and its
 * "Continue watching" preview channel. Updates via a ContentObserver, no polling.
 *
 * Android normally lets only privileged launchers read other apps' rows; on this TV a normal
 * launcher with READ_TV_LISTINGS may or may not see them. The flow logs how many rows it
 * could read, so we know whether the Simkl fallback is needed.
 */
class ContinueWatching(private val context: Context) {

	fun items(): Flow<List<ProgressItem>> = callbackFlow {
		fun load() {
			val rows = readWatchNext() .ifEmpty { readPreviewChannel() }
			trySend(rows)
		}
		val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
			override fun onChange(selfChange: Boolean) = load()
		}
		val resolver = context.contentResolver
		runCatching {
			resolver.registerContentObserver(TvContractCompat.WatchNextPrograms.CONTENT_URI, true, observer)
			resolver.registerContentObserver(TvContractCompat.PreviewPrograms.CONTENT_URI, true, observer)
		}.onFailure { Timber.w(it, "Can't observe TV provider") }
		load()
		awaitClose { resolver.unregisterContentObserver(observer) }
	}.conflate().distinctUntilChanged().flowOn(Dispatchers.IO)

	@SuppressLint("RestrictedApi")
	private fun readWatchNext(): List<ProgressItem> = query(TvContractCompat.WatchNextPrograms.CONTENT_URI) { c ->
		ProgressItem(
			key = "wn:" + c.str(TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID),
			title = c.str(TvContractCompat.WatchNextPrograms.COLUMN_TITLE) ?: return@query null,
			subtitle = subtitle(c),
			episode = c.str("episode_display_number") != null,
			progress = progress(c),
			artUri = c.str(TvContractCompat.WatchNextPrograms.COLUMN_POSTER_ART_URI),
			intentUri = c.str(TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI),
			lastEngagement = c.long(TvContractCompat.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS) ?: 0L,
			fromNuvio = c.str("package_name") == NUVIO,
		)
	}.also { Timber.i("Watch Next rows readable: %d", it.size) }
		.sortedByDescending { it.lastEngagement }

	@SuppressLint("RestrictedApi")
	private fun readPreviewChannel(): List<ProgressItem> = query(TvContractCompat.PreviewPrograms.CONTENT_URI) { c ->
		ProgressItem(
			key = "pp:" + c.str(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID),
			title = c.str(TvContractCompat.PreviewPrograms.COLUMN_TITLE) ?: return@query null,
			subtitle = subtitle(c),
			episode = c.str("episode_display_number") != null,
			progress = progress(c),
			artUri = c.str(TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI),
			intentUri = c.str(TvContractCompat.PreviewPrograms.COLUMN_INTENT_URI),
			lastEngagement = c.long("last_engagement_time_utc_millis") ?: 0L,
			fromNuvio = true,
		)
	}.also { Timber.i("Preview programs readable: %d", it.size) }

	fun launchIntent(item: ProgressItem): Intent? = item.intentUri?.let {
		runCatching { Intent.parseUri(it, Intent.URI_INTENT_SCHEME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }.getOrNull()
	}

	private fun <T> query(uri: Uri, map: (Cursor) -> T?): List<T> = runCatching {
		// Explicit columns: some TV providers (Android 11 on the family TV) fail on "all columns".
		val columns = buildList {
			addAll(listOf("package_name", "title", "internal_provider_id", "poster_art_uri", "intent_uri",
				"last_playback_position_millis", "duration_millis", "episode_display_number", "season_display_number"))
			if (uri == TvContractCompat.WatchNextPrograms.CONTENT_URI) add("last_engagement_time_utc_millis")
		}.toTypedArray()
		context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
			buildList {
				while (c.moveToNext()) {
					// Watch Next: every app (used as-is when Simkl isn't connected); preview channels: Nuvio's only.
					if (uri != TvContractCompat.WatchNextPrograms.CONTENT_URI && c.str("package_name") != NUVIO) continue
					map(c)?.let(::add)
				}
			}
		}.orEmpty()
	}.onFailure { Timber.w(it, "TV provider query failed: %s", uri) }.getOrDefault(emptyList())

	private fun progress(c: Cursor): Float? {
		val position = c.long("last_playback_position_millis") ?: return null
		val duration = c.long("duration_millis") ?: return null
		if (position <= 0 || duration <= 0) return null
		return (position.toFloat() / duration).coerceIn(0f, 1f)
	}

	private fun subtitle(c: Cursor): String? {
		val season = c.str("season_display_number")
		val episode = c.str("episode_display_number")
		val position = c.long("last_playback_position_millis") ?: 0L
		val duration = c.long("duration_millis") ?: 0L
		val left = if (position > 0 && duration > position) minutesLeft(duration - position) else null
		val ep = if (season != null && episode != null) "S$season E$episode" else null
		return when {
			ep != null && left != null -> "$ep, $left"
			ep != null -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_next_up, ep)
			left != null -> left
			else -> null
		}
	}

	private fun minutesLeft(ms: Long): String {
		return app.thelauncher.designsystem.Durations.minutes((ms / 60_000).toInt()).let { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_left, it) }
	}

	private fun Cursor.str(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let { if (isNull(it)) null else getString(it) }
	private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 }?.let { if (isNull(it)) null else getLong(it) }

	companion object {
		private const val NUVIO = "com.nuvio.tv"
	}
}
