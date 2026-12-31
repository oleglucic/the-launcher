package app.thelauncher.update

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import app.thelauncher.diag.Diagnostics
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
import nl.ndat.tvlauncher.BuildConfig
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** How "check for updates" in settings goes. */
sealed interface UpdateLook {
	data object Idle : UpdateLook
	data object Asking : UpdateLook
	data class Getting(val version: String) : UpdateLook
	/** Downloaded and checked; installs when nobody is looking. */
	data class Ready(val version: String) : UpdateLook
	data object UpToDate : UpdateLook
	data object NoInternet : UpdateLook
	data object Failed : UpdateLook

	/** For the diagnostics: a released app has no readable class names. */
	val name: String get() = when (this) {
		Idle -> "idle"
		Asking -> "asking"
		is Getting -> "getting"
		is Ready -> "ready"
		UpToDate -> "up_to_date"
		NoInternet -> "no_internet"
		Failed -> "failed"
	}

	val busy: Boolean get() = this is Asking || this is Getting
}

/**
 * Self-updater (ARCHITECTURE §8.1). No background job:
 * - [checkIfDue] (on Home resume, at most once a day) reads the latest release's update.json,
 *   downloads a newer APK to the cache and verifies its SHA-256.
 * - [askNow] (settings) does the same at once and says what happened.
 * - [installIfReady] (via [QuietInstall]: a minute after you opened another app, or when the
 *   TV's screen turns off) installs it via PackageInstaller, so the update never interrupts you. Android only accepts an APK signed
 *   with the same key. Self-updates need no confirmation (USER_ACTION_NOT_REQUIRED); if the
 *   system still asks (first time), the prompt shows next time Home opens.
 * - [announceIfUpdated] shows "Updated to x.y.z" once after an update.
 */
class Updater(private val context: Context) {
	private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)
	private val apk = File(context.cacheDir, "update.apk")

	/**
	 * Once a day, from Home. Only an answer counts as checked: without internet it waits for it, since
	 * Home is there before the Wi-Fi is, and a new TV gets its Wi-Fi long after setl.
	 */
	suspend fun checkIfDue() {
		if (!dueNow()) return
		if (!online() && !waitForInternet()) return
		oneAtATime.withLock { if (dueNow()) look {}.also(::remember) }
	}

	private fun dueNow() = due(System.currentTimeMillis(), prefs.getLong(KEY_CHECKED_AT, 0L), prefs.getLong(KEY_RETRY_AT, 0L))

	private fun remember(found: UpdateLook) {
		val now = System.currentTimeMillis()
		val pause = pause(found)
		if (pause != null) Diagnostics.count("update_retry:" + found.name)
		prefs.edit { if (pause == null) { putLong(KEY_CHECKED_AT, now); remove(KEY_RETRY_AT) } else putLong(KEY_RETRY_AT, now + pause) }
	}

	private fun online(): Boolean = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

	private val connectivity get() = context.getSystemService(ConnectivityManager::class.java)

	/** false: someone else is waiting already, or it took too long; the next time Home opens it's asked again. */
	private suspend fun waitForInternet(): Boolean {
		if (!waiting.compareAndSet(false, true)) return false
		val here = CompletableDeferred<Unit>()
		val callback = object : ConnectivityManager.NetworkCallback() {
			override fun onAvailable(network: Network) { here.complete(Unit) }
		}
		var listening = false
		return try {
			connectivity.registerDefaultNetworkCallback(callback)
			listening = true
			withTimeoutOrNull(WAIT_MS) { here.await(); delay(SETTLE_MS); true } ?: false
		} catch (e: CancellationException) {
			throw e
		} catch (e: RuntimeException) {
			false // too many callbacks, or the service is gone
		} finally {
			if (listening) runCatching { connectivity.unregisterNetworkCallback(callback) }
			waiting.set(false)
		}
	}

	/**
	 * "Check for updates" in settings. [look] says how it goes. It keeps going when the screen is
	 * closed; asking twice asks once. Who asks by hand also wants an update that was put off, or that
	 * once failed to install.
	 */
	fun askNow() {
		if (_look.value.busy) return
		_look.value = UpdateLook.Asking
		Diagnostics.count("update_asked")
		background.launch {
			val found = oneAtATime.withLock {
				look { _look.value = UpdateLook.Getting(it) }.also {
					if (pause(it) == null) remember(it)
					if (it is UpdateLook.Ready) prefs.edit { remove(KEY_DECLINED_AT); remove(KEY_FAILED_SHA) }
				}
			}
			Diagnostics.count("update_asked:" + found.name)
			_look.value = found
		}
	}

	private suspend fun look(getting: (String) -> Unit): UpdateLook = try {
		val release = newer(Http.get(UPDATE_JSON), BuildConfig.VERSION_CODE)
		when {
			release == null -> { apk.delete(); UpdateLook.UpToDate }
			prefs.getString(KEY_READY_SHA, null) == release.sha256 && apk.exists() -> UpdateLook.Ready(release.version)
			else -> {
				getting(release.version)
				// Beside the one that may be waiting: a download that breaks off never costs it.
				val fresh = File(apk.path + ".new")
				try {
					download(release.url, fresh)
					check(sha256(fresh).equals(release.sha256, ignoreCase = true)) { "SHA-256 mismatch" }
					check(fresh.renameTo(apk)) { "Update not saved" }
				} finally {
					fresh.delete()
				}
				prefs.edit {
					putString(KEY_READY_SHA, release.sha256)
					putString(KEY_READY_VERSION, release.version)
				}
				Diagnostics.count("update_ready")
				Timber.i("Update %s downloaded and verified", release.version)
				UpdateLook.Ready(release.version)
			}
		}
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		Timber.w(e, "Update check failed; will retry later")
		problem(e)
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
			Diagnostics.count("update_installed")
			Toast.makeText(context, app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.update_updated_to, BuildConfig.VERSION_NAME), Toast.LENGTH_LONG).show()
			prefs.edit { remove(KEY_PREVIOUS_VERSION); remove(KEY_READY_SHA); remove(KEY_READY_VERSION) }
			apk.delete()
		}
	}

	/** For the phone page: what [askNow] is doing or found, else what is waiting. */
	fun shown(): UpdateLook = look.value.let { now -> if (now == UpdateLook.Idle) readyVersion?.let { UpdateLook.Ready(it) } ?: now else now }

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

	/** What update.json says about a version newer than this one. */
	internal data class Release(val version: String, val url: String, val sha256: String)

	companion object {
		/** Home and settings each have an Updater, but there is one file. */
		private val oneAtATime = Mutex()
		private val waiting = AtomicBoolean()
		private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
		private val _look = MutableStateFlow<UpdateLook>(UpdateLook.Idle)
		/** What [askNow] is doing, or found. */
		val look: StateFlow<UpdateLook> = _look.asStateFlow()

		/** Settings opened again: an old answer isn't an answer any more. */
		fun forgetLook() = _look.update { if (it.busy) it else UpdateLook.Idle }

		/** null: this version is the newest. Throws when it isn't an answer to trust. */
		internal fun newer(json: String, installed: Int): Release? {
			val info = Http.json.parseToJsonElement(json) as? JsonObject
			fun str(key: String) = (info?.get(key) as? JsonPrimitive)?.contentOrNull
			val code = str("versionCode")?.toIntOrNull() ?: error("No version in update.json")
			if (code <= installed) return null
			return Release(
				version = str("versionName") ?: error("No name in update.json"),
				url = str("apkUrl")?.takeIf { it.startsWith("https://github.com/oleglucic/the-launcher/") } ?: error("Update from elsewhere"),
				sha256 = str("sha256") ?: error("No SHA-256 in update.json"),
			)
		}

		/** A time that is still to come was written by a clock that was wrong. */
		internal fun due(now: Long, checkedAt: Long, retryAt: Long): Boolean =
			now - checkedAt !in 0 until CHECK_EVERY_MS && retryAt - now !in 1..CHECK_EVERY_MS

		/** How long until it is tried again; null: that was an answer, tomorrow is soon enough. */
		internal fun pause(found: UpdateLook): Long? = when (found) {
			UpdateLook.NoInternet -> 5 * 60 * 1000L
			UpdateLook.Failed -> 3 * 60 * 60 * 1000L
			else -> null
		}

		internal fun problem(e: Exception): UpdateLook =
			when (e) {
				is java.net.UnknownHostException, is java.net.SocketException, is java.net.SocketTimeoutException,
				is java.net.ProtocolException, is javax.net.ssl.SSLException -> UpdateLook.NoInternet
				else -> UpdateLook.Failed // also a TV that is full
			}

		private const val UPDATE_JSON = "https://github.com/oleglucic/the-launcher/releases/latest/download/update.json"
		private const val CHECK_EVERY_MS = 24 * 60 * 60 * 1000L
		private const val WAIT_MS = 30 * 60 * 1000L
		/** Connected isn't yet reachable. */
		private const val SETTLE_MS = 5_000L
		private const val KEY_CHECKED_AT = "checked_at"
		private const val KEY_RETRY_AT = "retry_at"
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
		Diagnostics.init(context.applicationContext)
		Diagnostics.count("update_status:" + intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999))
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
