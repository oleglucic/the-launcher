package app.thelauncher.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.content.edit
import app.thelauncher.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import nl.ndat.tvlauncher.BuildConfig
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Self-updater (ARCHITECTURE §8.1). No background job:
 * - [checkIfDue] (on Home resume, at most once a day) reads the latest release's update.json,
 *   downloads a newer APK to the cache and verifies its SHA-256.
 * - [installIfReady] (via [QuietInstall]: a minute after you opened another app, or when the
 *   TV's screen turns off) installs it via PackageInstaller, so the update never interrupts you. Android only accepts an APK signed
 *   with the same key. Self-updates need no confirmation (USER_ACTION_NOT_REQUIRED); if the
 *   system still asks (first time), the prompt shows next time Home opens.
 * - [announceIfUpdated] shows "Updated to x.y.z" once after an update.
 */
class Updater(private val context: Context) {
	private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)
	private val apk = File(context.cacheDir, "update.apk")
	private val mutex = Mutex()

	suspend fun checkIfDue(now: Long = System.currentTimeMillis()) = mutex.withLock {
		if (now - prefs.getLong(KEY_CHECKED_AT, 0L) < CHECK_EVERY_MS) return@withLock
		prefs.edit { putLong(KEY_CHECKED_AT, now) }
		runCatching {
			val info = Http.json.parseToJsonElement(Http.get(UPDATE_JSON)).jsonObject
			val code = info.str("versionCode")?.toIntOrNull() ?: return@runCatching
			if (code <= BuildConfig.VERSION_CODE) {
				apk.delete()
				return@runCatching
			}
			val sha = info.str("sha256") ?: return@runCatching
			val url = info.str("apkUrl")?.takeIf { it.startsWith("https://github.com/oleglucic/the-launcher/") } ?: return@runCatching
			if (prefs.getString(KEY_READY_SHA, null) == sha && apk.exists()) return@runCatching
			download(url, apk)
			check(sha256(apk).equals(sha, ignoreCase = true)) { "SHA-256 mismatch" }
			prefs.edit {
				putString(KEY_READY_SHA, sha)
				putString(KEY_READY_VERSION, info.str("versionName"))
			}
			app.thelauncher.diag.Diagnostics.count("update_ready")
			Timber.i("Update %s downloaded and verified", info.str("versionName"))
		}.onFailure {
			apk.delete()
			Timber.w(it, "Update check failed; will retry tomorrow")
		}
	}

	/**
	 * Install a verified update now (call when Home is in the background). Hashing and copying the
	 * ~10 MB APK run on a background thread; an update that failed to install isn't retried until a
	 * newer one arrives.
	 */
	fun installIfReady() {
		// Android 11 asks before every update: never in the background, Home offers it (UpdateCard).
		if (promptNeeded) return
		val sha = prefs.getString(KEY_READY_SHA, null) ?: return
		if (prefs.getString(KEY_FAILED_SHA, null) == sha) return
		// The system's "install update?" prompt (always shown on Android 11) was declined or
		// dismissed: ask again tomorrow, not every time Home goes to the background.
		if (System.currentTimeMillis() - prefs.getLong(KEY_DECLINED_AT, 0L) < CHECK_EVERY_MS) return
		Thread({ install(sha) }, "launcher-update").start()
	}

	private fun install(sha: String) {
		if (!apk.exists() || runCatching { sha256(apk) }.getOrNull()?.equals(sha, true) != true) return
		runCatching {
			val installer = context.packageManager.packageInstaller
			val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
				setAppPackageName(context.packageName)
				if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
			}
			val id = installer.createSession(params)
			installer.openSession(id).use { session ->
				session.openWrite("launcher.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
				val status = PendingIntent.getBroadcast(
					context, 0, Intent(context, UpdateStatusReceiver::class.java),
					PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
				)
				session.commit(status.intentSender)
			}
			prefs.edit { putString(KEY_PREVIOUS_VERSION, BuildConfig.VERSION_NAME) }
			Timber.i("Installing update…")
		}.onFailure { Timber.w(it, "Update install failed; will retry") }
	}

	/** Android 11 and older can't update without the system's prompt. */
	val promptNeeded: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

	/** Version to offer on Home's update card, or null (Android 12+, nothing ready, or "Later" today). */
	fun offer(): String? {
		if (!promptNeeded) return null
		val sha = prefs.getString(KEY_READY_SHA, null) ?: return null
		if (prefs.getString(KEY_FAILED_SHA, null) == sha) return null
		if (System.currentTimeMillis() - prefs.getLong(KEY_DECLINED_AT, 0L) < CHECK_EVERY_MS) return null
		return readyVersion
	}

	/** "Install now" on the card: Android's prompt follows right away. */
	fun installNow() {
		val sha = prefs.getString(KEY_READY_SHA, null) ?: return
		confirmNow = true
		Thread({ install(sha) }, "launcher-update").start()
	}

	/** "Later" / Back on the card: ask again tomorrow. */
	fun later() = markDeclined(context)

	/** If the system wanted a confirmation, show it now (Home is in front). */
	fun showPendingConfirmation(): Boolean {
		val intent = pendingConfirmation ?: return false
		pendingConfirmation = null
		return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
	}

	fun announceIfUpdated() {
		val previous = prefs.getString(KEY_PREVIOUS_VERSION, null) ?: return
		if (previous != BuildConfig.VERSION_NAME) {
			app.thelauncher.diag.Diagnostics.count("update_installed")
			Toast.makeText(context, app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.update_updated_to, BuildConfig.VERSION_NAME), Toast.LENGTH_LONG).show()
			prefs.edit { remove(KEY_PREVIOUS_VERSION); remove(KEY_READY_SHA); remove(KEY_READY_VERSION) }
			apk.delete()
		}
	}

	val readyVersion: String? get() = prefs.getString(KEY_READY_VERSION, null)?.takeIf { apk.exists() }

	private suspend fun download(url: String, to: File) = withContext(Dispatchers.IO) {
		var current = URL(url)
		repeat(5) { // follow GitHub's redirects to its CDN (HTTPS only)
			val c = current.openConnection() as HttpURLConnection
			c.instanceFollowRedirects = false
			c.connectTimeout = 15_000
			c.readTimeout = 30_000
			try {
				when (c.responseCode) {
					in 300..399 -> {
						val next = URL(current, c.getHeaderField("Location"))
						check(next.protocol == "https") { "Insecure redirect" }
						current = next
					}
					200 -> {
						c.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
						return@withContext
					}
					else -> error("HTTP ${c.responseCode}")
				}
			} finally {
				c.disconnect()
			}
		}
		error("Too many redirects")
	}

	private fun sha256(file: File): String {
		val digest = MessageDigest.getInstance("SHA-256")
		file.inputStream().use { input ->
			val buf = ByteArray(64 * 1024)
			while (true) {
				val n = input.read(buf)
				if (n < 0) break
				digest.update(buf, 0, n)
			}
		}
		return digest.digest().joinToString("") { "%02x".format(it) }
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

	companion object {
		private const val UPDATE_JSON = "https://github.com/oleglucic/the-launcher/releases/latest/download/update.json"
		private const val CHECK_EVERY_MS = 24 * 60 * 60 * 1000L
		private const val KEY_CHECKED_AT = "checked_at"
		private const val KEY_READY_SHA = "ready_sha"
		private const val KEY_READY_VERSION = "ready_version"
		private const val KEY_PREVIOUS_VERSION = "previous_version"
		private const val KEY_FAILED_SHA = "failed_sha"
		private const val KEY_DECLINED_AT = "declined_at"

		/**
		 * Called by [UpdateStatusReceiver] when the install prompt was declined or dismissed (Back,
		 * TV turned off). Not a failure: the same update is offered again a day later. Before this,
		 * a dismissed prompt on the family TV (Android 11) blocked 0.8.7 for good.
		 */
		fun markDeclined(context: Context) {
			context.getSharedPreferences("updater", Context.MODE_PRIVATE).edit {
				putLong(KEY_DECLINED_AT, System.currentTimeMillis())
			}
		}

		/** Called by [UpdateStatusReceiver]: don't retry this download until a newer update comes. */
		fun markFailed(context: Context) {
			val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)
			prefs.getString(KEY_READY_SHA, null)?.let { prefs.edit { putString(KEY_FAILED_SHA, it) } }
		}

		/** Set by [UpdateStatusReceiver] when the system wants the user to confirm. */
		@Volatile var pendingConfirmation: Intent? = null

		/** Set by [installNow]: the user is waiting, so show the system's prompt at once. */
		@Volatile var confirmNow = false
	}
}

/** Install result from PackageInstaller. */
class UpdateStatusReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		app.thelauncher.diag.Diagnostics.init(context.applicationContext)
		app.thelauncher.diag.Diagnostics.count("update_status:" + intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999))
		when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
			PackageInstaller.STATUS_PENDING_USER_ACTION -> {
				@Suppress("DEPRECATION")
				val confirm: Intent? = intent.getParcelableExtra(Intent.EXTRA_INTENT)
				if (Updater.confirmNow && confirm != null) {
					Updater.confirmNow = false
					runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
						.onFailure { Updater.pendingConfirmation = confirm }
					return
				}
				Updater.pendingConfirmation = confirm
				Timber.i("Update needs a one-time confirmation; shown next time Home opens")
			}
			PackageInstaller.STATUS_SUCCESS -> Timber.i("Update installed")
			PackageInstaller.STATUS_FAILURE_ABORTED -> {
				Timber.i("Update prompt declined; asking again tomorrow")
				Updater.markDeclined(context)
			}
			else -> {
				Timber.w("Update failed: %d %s", status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
				Updater.markFailed(context)
			}
		}
	}
}
