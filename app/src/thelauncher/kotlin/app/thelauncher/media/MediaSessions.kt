package app.thelauncher.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.Immutable
import androidx.core.content.getSystemService
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import timber.log.Timber

/**
 * Empty on purpose: being an enabled notification listener is what lets the launcher read
 * other apps' media sessions (granted once over adb, see README / setup script).
 */
class MediaListenerService : NotificationListenerService()

/** Remote control for a session, kept out of the UI state's equality. */
class SessionControls internal constructor(private val controller: MediaController) {
	fun playPause(playing: Boolean) = if (playing) controller.transportControls.pause() else controller.transportControls.play()
	fun next() = controller.transportControls.skipToNext()
	fun previous() = controller.transportControls.skipToPrevious()
	fun skipTo(queueId: Long) = controller.transportControls.skipToQueueItem(queueId)

	/** Jump N tracks ahead with plain "next" (works for the Web API queue too). */
	suspend fun skipAhead(count: Int) = repeat(count.coerceIn(1, 10)) {
		controller.transportControls.skipToNext()
		kotlinx.coroutines.delay(350)
	}
	fun play() = controller.transportControls.play()
	fun seekTo(ms: Long) = controller.transportControls.seekTo(ms)
	val packageName: String get() = controller.packageName
	override fun equals(other: Any?) = other is SessionControls && other.controller.sessionToken == controller.sessionToken
	override fun hashCode() = controller.sessionToken.hashCode()
}

@Immutable
data class QueueTrack(val id: Long, val title: String, val subtitle: String?, val art: Bitmap?, val artUrl: String? = null)

@Immutable
sealed interface NowPlaying {
	data object None : NowPlaying

	data class Music(
		val title: String,
		val artist: String?,
		val album: String?,
		val art: Bitmap?,
		val playing: Boolean,
		val positionMs: Long,
		val positionAt: Long, // SystemClock.elapsedRealtime() when positionMs was reported
		val speed: Float,
		val durationMs: Long,
		val upNext: List<QueueTrack>,
		val controls: SessionControls,
		/** Link to the cover when the app sends one ([CoverArt] loads it if [art] is missing or tiny). */
		val artUri: String? = null,
	) : NowPlaying {
		/** Live position, extrapolated between session updates (no polling of the session). */
		fun positionNow(): Long = if (!playing) positionMs
		else (positionMs + ((SystemClock.elapsedRealtime() - positionAt) * speed).toLong()).coerceAtMost(durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
	}

	data class VideoPaused(
		val title: String,
		val subtitle: String?,
		val art: Bitmap?,
		val positionMs: Long,
		val durationMs: Long,
		val controls: SessionControls,
	) : NowPlaying
}

/**
 * Watches media sessions through MediaSessionManager (callbacks only, no polling):
 * Nuvio paused → [NowPlaying.VideoPaused]; Spotify playing (or paused within the last 10 min,
 * so the hero doesn't vanish the moment you press pause) → [NowPlaying.Music]; else None.
 */
class MediaSessions(private val context: Context) {
	fun state(): Flow<NowPlaying> = callbackFlow {
		val manager = context.getSystemService<MediaSessionManager>()
		val component = ComponentName(context, MediaListenerService::class.java)
		val handler = Handler(Looper.getMainLooper())
		val attached = mutableMapOf<String, Pair<MediaController, MediaController.Callback>>()
		val lastPlayingAt = mutableMapOf<String, Long>()

		var showingPlaying = false
		fun emit() {
			val now = compute(attached.values.map { it.first }, lastPlayingAt)
			showingPlaying = now is NowPlaying.Music && now.playing
			trySend(now)
		}
		// An app that froze while "playing" sends no more updates: re-check once a minute while
		// music shows as playing, so a stuck session (see [isReallyPlaying]) leaves Home.
		val recheck = object : Runnable {
			override fun run() {
				if (showingPlaying) {
					// Only tell Home when it actually changed (a stuck session ran out): no redraw otherwise.
					val now = compute(attached.values.map { it.first }, lastPlayingAt)
					if (!(now is NowPlaying.Music && now.playing)) emit()
				}
				handler.postDelayed(this, RECHECK_MS)
			}
		}
		handler.postDelayed(recheck, RECHECK_MS)

		fun attach(list: List<MediaController>?) {
			val relevant = list.orEmpty().filter { it.packageName == SPOTIFY || it.packageName == NUVIO }
			val keys = relevant.map { it.sessionToken.toString() }.toSet()
			(attached.keys - keys).forEach { key -> attached.remove(key)?.let { (c, cb) -> c.unregisterCallback(cb) } }
			relevant.forEach { controller ->
				val key = controller.sessionToken.toString()
				if (key in attached) return@forEach
				val callback = object : MediaController.Callback() {
					override fun onPlaybackStateChanged(state: PlaybackState?) { emit() }
					override fun onMetadataChanged(metadata: MediaMetadata?) { emit() }
					override fun onQueueChanged(queue: MutableList<android.media.session.MediaSession.QueueItem>?) { emit() }
					override fun onSessionDestroyed() { attached.remove(key); emit() }
				}
				controller.registerCallback(callback, handler)
				attached[key] = controller to callback
			}
			emit()
		}

		val listener = MediaSessionManager.OnActiveSessionsChangedListener { attach(it) }
		val granted = runCatching {
			manager?.addOnActiveSessionsChangedListener(listener, component, handler)
			attach(manager?.getActiveSessions(component))
		}.onFailure { Timber.w("Media sessions unavailable (grant notification listener access): %s", it.message) }.isSuccess
		if (!granted) trySend(NowPlaying.None)

		awaitClose {
			handler.removeCallbacks(recheck)
			runCatching { manager?.removeOnActiveSessionsChangedListener(listener) }
			attached.values.forEach { (c, cb) -> c.unregisterCallback(cb) }
		}
	}.conflate()

	private fun compute(controllers: List<MediaController>, lastPlayingAt: MutableMap<String, Long>): NowPlaying {
		val now = SystemClock.elapsedRealtime()
		controllers.forEach { c ->
			if (c.isReallyPlaying(now)) lastPlayingAt[c.packageName] = now
		}
		controllers.firstOrNull { it.packageName == NUVIO && it.playbackState?.state == PlaybackState.STATE_PAUSED }?.let { c ->
			val m = c.metadata
			val title = m?.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: m?.text(MediaMetadata.METADATA_KEY_TITLE)
			if (title != null && m != null) {
				return NowPlaying.VideoPaused(
					title = title,
					subtitle = m.text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: m.text(MediaMetadata.METADATA_KEY_ARTIST),
					art = m.art(),
					positionMs = c.playbackState?.position ?: 0L,
					durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION),
					controls = SessionControls(c),
				)
			}
		}
		controllers.firstOrNull { c ->
			c.packageName == SPOTIFY && (c.isReallyPlaying(now) ||
				(c.playbackState?.state == PlaybackState.STATE_PAUSED && now - (lastPlayingAt[c.packageName] ?: 0L) < PAUSE_GRACE_MS))
		}?.let { c ->
			val m = c.metadata ?: return@let
			val state = c.playbackState
			val currentId = state?.activeQueueItemId ?: -1L
			val queue = c.queue.orEmpty()
			val currentIndex = queue.indexOfFirst { it.queueId == currentId }
			return NowPlaying.Music(
				title = m.text(MediaMetadata.METADATA_KEY_TITLE) ?: m.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return@let,
				artist = m.text(MediaMetadata.METADATA_KEY_ARTIST),
				album = m.text(MediaMetadata.METADATA_KEY_ALBUM),
				art = m.art(),
				playing = c.isReallyPlaying(now),
				positionMs = state?.position ?: 0L,
				positionAt = state?.lastPositionUpdateTime?.takeIf { it > 0 } ?: now,
				speed = state?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
				durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION),
				upNext = queue.drop(if (currentIndex >= 0) currentIndex + 1 else 0).take(3).map { item ->
					QueueTrack(
						id = item.queueId,
						title = item.description.title?.toString().orEmpty(),
						subtitle = item.description.subtitle?.toString(),
						art = item.description.iconBitmap,
					)
				},
				controls = SessionControls(c),
				artUri = m.text(MediaMetadata.METADATA_KEY_ALBUM_ART_URI) ?: m.text(MediaMetadata.METADATA_KEY_ART_URI) ?: m.text(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
			)
		}
		return NowPlaying.None
	}

	/**
	 * "Playing" that is believable: Spotify's TV app can leave its session at PLAYING after the
	 * last track ended (family TV: "Born to Die" frozen at 4:45 for hours, no sound). Stopped when
	 * no music is coming out of the TV (AudioManager, no permission needed) and the app hasn't
	 * updated its state for [STALE_MS], or when the position runs well past the track's end.
	 */
	/** Per app: when its "playing" session was first seen parked at the end of its song. */
	private val atEndSince = mutableMapOf<String, Long>()
	private var lastLogged = ""

	/*
	 * Note: Android doesn't give apps the session's own timestamp. For a playing session it
	 * extrapolates the position to "now", capped at the song's length, and stamps it with the
	 * current time. A frozen session therefore looks like "updated just now, at 4:45 of 4:45".
	 * Real playback moves to the next song (or pauses) within a second or two of the end, so a
	 * session that stays at the end for [STALE_MS] isn't playing.
	 */
	private fun MediaController.isReallyPlaying(now: Long): Boolean {
		val s = playbackState ?: return false
		if (s.state !in PLAYING_STATES) return false
		if (s.state != PlaybackState.STATE_PLAYING) return true
		val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
		val atEnd = duration > 0 && s.position >= duration - END_SLACK_MS
		if (!atEnd) {
			atEndSince.remove(packageName)
			return true
		}
		val since = atEndSince.getOrPut(packageName) { now }
		val stale = now - since > STALE_MS
		val line = "$packageName ${s.position / 1000}/${duration / 1000} stale=$stale"
		if (stale && lastLogged != line) {
			lastLogged = line
			timber.log.Timber.i("Media %s: \"playing\" but parked at the end of the song (%d of %d s) for %d s: treated as stopped", packageName, s.position / 1000, duration / 1000, (now - since) / 1000)
			app.thelauncher.diag.Diagnostics.count("media_stale:at_end")
		}
		return !stale
	}

	private fun MediaMetadata.text(key: String): String? = getString(key)?.takeIf { it.isNotBlank() }
	private fun MediaMetadata.art(): Bitmap? =
		getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: getBitmap(MediaMetadata.METADATA_KEY_ART) ?: getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

	companion object {
		const val SPOTIFY = "com.spotify.tv.android"
		const val NUVIO = "com.nuvio.tv"
		private val PLAYING_STATES = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING)
		private const val PAUSE_GRACE_MS = 10 * 60 * 1000L
		private const val STALE_MS = 10_000L
		private const val END_SLACK_MS = 1_500L
		private const val RECHECK_MS = 15_000L
	}
}
