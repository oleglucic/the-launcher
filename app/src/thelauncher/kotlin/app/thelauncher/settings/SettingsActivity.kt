package app.thelauncher.settings

import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawBehind
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.setValue
import app.thelauncher.designsystem.component.tvClickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.net.Http
import app.thelauncher.progress.SimklState
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** On/off switches the phone page can change (validated in /api/save). */
private val PAGE_SWITCHES = setOf("service_slides", "watchlist_hero", "hide_seen", "time_of_day", "ps_nudge")
private val PAGE_EXTRAS = PAGE_SWITCHES + setOf("spoiler_free", "hero_layout", "settings_button", "play_button")

/** PIN being set from the PIN lock row: null = not setting, "" = first entry, else the first entry to confirm. */
private val pinFlow = androidx.compose.runtime.mutableStateOf<String?>(null)

/**
 * setl settings: the six groups ([SettingsScreen]), the sign-ins they start, and the phone setup
 * page, which the TV itself serves while this screen is open.
 */
class SettingsActivity : ComponentActivity() {
	private val config by lazy { LauncherConfig(applicationContext) }
	private val simkl by lazy { app.thelauncher.home.Repos.simkl(applicationContext) }
	private val hero by lazy { app.thelauncher.home.Repos.hero(applicationContext) }
	private val spotify by lazy { app.thelauncher.home.Repos.spotify(applicationContext) }
	private val spotifyLogin = mutableStateOf<String?>(null) // Spotify login URL shown as QR
	private var server: SetupServer? = null
	private val setupUrl = mutableStateOf<String?>(null)
	private val revision = mutableStateOf(0) // bumps when the phone saved something
	private var signIn: Job? = null
	private val torBox by lazy { app.thelauncher.home.Repos.torBox(applicationContext) }
	private var torBoxSignIn: Job? = null
	/** The first start, or once more from the end of settings. */
	private val first = mutableStateOf(false)
	private val apps = mutableStateOf(0)
	@Volatile private var manifestCache: Pair<String, String>? = null

	private var jankStats: androidx.metrics.performance.JankStats? = null

	override fun onResume() {
		super.onResume()
		app.thelauncher.diag.Diagnostics.panel = "settings"
		jankStats?.isTrackingEnabled = true
	}

	override fun onPause() {
		jankStats?.isTrackingEnabled = false
		app.thelauncher.diag.Diagnostics.panel = null
		super.onPause()
	}

	private var dusk: app.thelauncher.screensaver.Dusk? = null

	override fun onUserInteraction() { super.onUserInteraction(); dusk?.touched() }

	override fun onCreate(savedInstanceState: Bundle?) {
		app.thelauncher.designsystem.L10n.init(this) // before anything reads the UI language
		super.onCreate(savedInstanceState)
		// "Start over", updates and the square for the phone aren't for a guest.
		if (app.thelauncher.profile.Profiles.list(this).isGuest) return finish()
		dusk = app.thelauncher.screensaver.Dusk(this)
		noWindowAnimation(open = true) // the panel slides in by itself
		app.thelauncher.diag.Diagnostics.init(applicationContext)
		app.thelauncher.diag.Diagnostics.count("settings_open")
		// Smoothness of this screen too (its own window), counted as "settings".
		jankStats = runCatching { androidx.metrics.performance.JankStats.createAndTrack(window) { app.thelauncher.diag.Diagnostics.frame(it) } }.getOrNull()
		first.value = savedInstanceState?.getBoolean(EXTRA_FIRST) ?: intent.getBooleanExtra(EXTRA_FIRST, false)
		lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) { apps.value = runCatching { launchable() }.getOrDefault(0) }
		hero.items // creates the shared hero repository, which refetches when settings change here
		setContent {
			val simklState by simkl.state.collectAsState()
			val spotifyConnected by spotify.connected.collectAsState()
			val torBoxState by torBox.state.collectAsState()
			val torBoxPin = torBoxState as? app.thelauncher.stream.TorBoxState.Pin
			LauncherTheme {
				// PIN lock: ask before showing anything (Back leaves).
				var unlocked by remember { mutableStateOf(!app.thelauncher.lock.PinLock.isSet(this@SettingsActivity)) }
				if (!unlocked) {
					app.thelauncher.lock.PinPad(
						title = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.pin_enter),
						onPin = { pin -> app.thelauncher.lock.PinLock.check(this@SettingsActivity, pin).also { if (it) unlocked = true } },
						onCancel = { finish(); noWindowAnimation(open = false) },
					)
					return@LauncherTheme
				}
				androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
				if (first.value) FirstEvening(
					apps = apps.value, url = setupUrl.value,
					onApps = { appsAsked.intValue++; firstDone(); leave() },
					onFilms = { firstDone(); first.value = false },
					onDone = { firstDone(); leave() },
				) else SettingsScreen(
					config = config,
					accounts = Accounts(
						simkl = simklState,
						onSimkl = {
							// Signed in before setl could send progress: once more, with permission.
							if (simklState == SimklState.SignedIn && !simkl.needsReconnect) simkl.signOut()
							else if (signIn?.isActive != true) signIn = lifecycleScope.launch { runCatching { simkl.signIn() } }
						},
						torBox = torBoxState,
						onTorBox = {
							when (torBoxState) {
								app.thelauncher.stream.TorBoxState.SignedIn -> { app.thelauncher.home.Repos.clearPlayer(applicationContext); revision.value++ }
								is app.thelauncher.stream.TorBoxState.Pin -> torBoxSignIn?.cancel()
								app.thelauncher.stream.TorBoxState.SignedOut -> if (torBoxSignIn?.isActive != true) {
									spotifyLogin.value = null
									torBoxSignIn = lifecycleScope.launch { runCatching { torBox.signIn() } }
								}
							}
						},
						spotify = if (spotify.available) spotifyConnected else null,
						spotifyLogin = spotifyLogin.value != null,
						onSpotify = {
							when {
								spotifyConnected -> spotify.signOut()
								spotifyLogin.value != null -> spotifyLogin.value = null
								else -> spotifyLogin.value = setupUrl.value?.let { url ->
									val hostPort = url.removePrefix("http://").substringBefore("/")
									spotify.authorizeUrl("$hostPort|${server?.key}")
								}
							}
						},
					),
					qr = torBoxPin?.qrUrl ?: spotifyLogin.value ?: setupUrl.value,
					revision = revision.value,
					pinOpen = pinFlow.value != null,
					onPin = { pinFlow.value = "" },
					onFirstEvening = { first.value = true },
					onClose = {
						finish()
						noWindowAnimation(open = false)
					},
				)
				// Setting a PIN: enter it, then once more to confirm.
				pinFlow.value?.let { first ->
					app.thelauncher.lock.PinPad(
						title = if (first.isEmpty()) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.pin_choose) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.pin_confirm),
						onPin = { pin ->
							when {
								first.isEmpty() -> { pinFlow.value = pin; true }
								pin == first -> { app.thelauncher.lock.PinLock.set(this@SettingsActivity, pin); pinFlow.value = null; revision.value++; true }
								else -> { pinFlow.value = ""; false }
							}
						},
						onCancel = { pinFlow.value = null },
					)
				}
				}
			}
		}
	}


	private fun firstDone() = config.set(LauncherConfig.KEY_FIRST_EVENING, "done")

	private fun leave() {
		finish()
		noWindowAnimation(open = false)
	}

	/** Apps made for the TV, ours left out. */
	private fun launchable(): Int = packageManager
		.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
		.map { it.activityInfo.packageName }.distinct().count { it != packageName }

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putBoolean(EXTRA_FIRST, first.value)
	}

	companion object { const val EXTRA_FIRST = "first_evening" }

	@Suppress("OVERRIDE_DEPRECATION") // one request here; the result API would be heavier
	override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
		super.onRequestPermissionsResult(requestCode, permissions, grantResults)
		if (requestCode == 21) app.thelauncher.diag.Diagnostics.count(if (QuickStatus.namesAllowed(this)) "quick_names_granted" else "quick_names_denied")
		revision.value++
	}

	override fun onStart() {
		super.onStart()
		val s = SetupServer(::handle)
		val port = s.start(lifecycleScope)
		server = s
		val ip = SetupServer.localAddress()
		setupUrl.value = if (port != null && ip != null) "http://$ip:$port/?k=${s.key}" else null
	}

	override fun onStop() {
		app.thelauncher.keys.KeyRemap.stopLearning(this) // leaving settings ends "press the YouTube button"
		server?.stop() // the setup page only works while this screen is open
		server = null
		signIn?.cancel()
		torBoxSignIn?.cancel()
		super.onStop()
	}

	private val phone by lazy {
		PhoneApi(applicationContext, lifecycleScope) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { revision.value++ } }
	}

	private suspend fun handle(req: SetupServer.Request): SetupServer.Response {
		fun json(o: JsonObject, status: Int = 200) = SetupServer.Response(status, "application/json", o.toString())
		fun err(msg: String) = json(buildJsonObject { put("error", msg) }, 400)
		phone.answer(req.method, req.path, req.body)?.let { (status, answer) -> return json(answer, status) }
		return when {
			req.method == "GET" && req.path == "/" -> SetupServer.Response(200, "text/html; charset=utf-8", SetupPage.html(server?.key.orEmpty()))
			req.method == "GET" && req.path == "/spotify" -> {
				val ok = req.query["code"]?.let { runCatching { spotify.exchange(it) }.getOrDefault(false) } ?: false
				kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { if (ok) spotifyLogin.value = null }
				SetupServer.Response(
					200, "text/html; charset=utf-8",
					"<!doctype html><meta name=viewport content='width=device-width'><body style='background:#000;color:#fff;font:18px system-ui;display:grid;place-items:center;min-height:90vh;text-align:center'>" +
						(if (ok) "<div><h2>Spotify connected</h2><p>You can close this page.</p></div>" else "<div><h2>Couldn't connect Spotify</h2><p>Try again from the TV.</p></div>"),
				)
			}
			req.path == "/api/diagnostics" -> SetupServer.Response(
				200, "application/json; charset=utf-8",
				app.thelauncher.diag.Diagnostics.export(applicationContext, nl.ndat.tvlauncher.BuildConfig.VERSION_NAME),
			)
			req.method == "GET" && req.path == "/api/setup" -> SetupServer.Response(200, "application/json; charset=utf-8", app.thelauncher.config.SetupBackup.export(applicationContext, everything = req.query["all"] == "1"))
			req.method == "POST" && req.path == "/api/setup" -> {
				val n = runCatching { app.thelauncher.config.SetupBackup.import(applicationContext, req.body) }
					.onSuccess { app.thelauncher.diag.Diagnostics.count("setup_import") }
					.getOrElse { app.thelauncher.diag.Diagnostics.count("setup_import_fail"); return err(it.message ?: "Not a setup file") }
				kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { revision.value++ }
				json(buildJsonObject { put("ok", true); put("count", n) })
			}
			req.path == "/api/state" -> json(
				buildJsonObject {
					put("catalog_url", config.catalogManifestUrl.orEmpty())
					put("catalog_names", buildJsonArray { config.catalogNames.forEach { add(JsonPrimitive(it)) } })
					put("tmdb_set", config.hasOwnTmdbKey)
					put("screensaver_sources", config.screensaverSources.joinToString(","))
					put("screensaver_mix", config.screensaverMix)
					put("screensaver_seconds", config.screensaverSeconds.toString())
					put("screensaver_caption", config.screensaverCaption)
					put("translator_set", config.translatorKey != null)
					put("translator_region", config.translatorRegion.orEmpty())
					val loc = app.thelauncher.home.Repos.weather(this@SettingsActivity).location
					loc.auto()?.let { put("location_auto", it.name + (if (it.source == "ip") " (by internet address)" else " (by Wi-Fi)")) }
					loc.manual()?.let { put("location_manual", it.name) }
					put("unsplash_set", config.unsplashKey != null)
					put("extra_addons", config.raw("extra_addons").orEmpty())
					put("stream_addons", config.raw("stream_addons").orEmpty())
					put("subtitle_addons", config.raw("subtitle_addons").orEmpty())
					put("badges_url", config.badges?.takeIf { it.startsWith("https://") }.orEmpty())
					put("badges_file", config.badges?.startsWith("{") == true)
					put("mdblist_set", config.raw("mdblist_key") != null)
					put("extras", buildJsonObject {
						put("hero_layout", if (config.fullScreenHero) "full" else "classic")
						put("settings_button", if (config.settingsButtonPanel) "panel" else "settings")
						put("play_button", config.playButton)
						put("spoiler_free", if (config.spoilerFree) "on" else "off")
						PAGE_SWITCHES.forEach { k -> put(k, if (config.raw(k) == "off") "off" else "on") }
					})
				},
			)
			req.method == "POST" && req.path == "/api/catalogs" -> {
				val url = runCatching { Http.json.parseToJsonElement(req.body).jsonObject["url"].str() }.getOrNull()
				if (url == null || !url.startsWith("https://")) return err("Enter an https:// manifest URL")
				runCatching {
					val text = manifestCache?.takeIf { it.first == url }?.second ?: Http.get(url, timeoutMs = 8_000).also { manifestCache = url to it }
					val manifest = Http.json.parseToJsonElement(text).jsonObject
					val catalogs = manifest["catalogs"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
						.filter { c -> (c["extraRequired"] as? JsonArray).isNullOrEmpty() && (c["extra"] as? JsonArray).orEmpty().none { ((it as? JsonObject)?.get("isRequired") as? JsonPrimitive)?.contentOrNull == "true" } }
					json(buildJsonObject {
						put("catalogs", buildJsonArray {
							catalogs.forEach { c -> add(buildJsonObject { put("name", c["name"].str().orEmpty()); put("type", c["type"].str().orEmpty()) }) }
						})
					})
				}.getOrElse { err("Couldn't load that addon (${it.message})") }
			}
			req.path == "/api/addons" -> runCatching { json(buildJsonObject { put("addons", app.thelauncher.stream.AddonCatalog.list()) }) }.getOrElse { err("Couldn't load the list, try again") }
			req.path == "/api/sources" -> runCatching { json(buildJsonObject { put("sources", app.thelauncher.stream.SourceCredits.list(config)) }) }.getOrElse { err("Couldn't ask your sources") }
			req.method == "POST" && req.path == "/api/places" -> {
				val q = runCatching { Http.json.parseToJsonElement(req.body).jsonObject["q"].str() }.getOrNull()
				if (q.isNullOrBlank() || q.length < 2) return err("Type a town or city")
				runCatching { app.thelauncher.weather.LocationRepository.search(q) }.fold(
					onSuccess = { places ->
						json(buildJsonObject {
							put("places", buildJsonArray {
								places.forEach { p -> add(buildJsonObject { put("name", p.name); put("lat", p.lat); put("lon", p.lon) }) }
							})
						})
					},
					onFailure = { err("Search failed, try again") },
				)
			}
			req.method == "POST" && req.path == "/api/location" -> {
				val body = runCatching { Http.json.parseToJsonElement(req.body).jsonObject }.getOrNull() ?: return err("Bad request")
				val weather = app.thelauncher.home.Repos.weather(this@SettingsActivity)
				if (body["auto"].str() == "true") {
					weather.location.clearManual()
					weather.location.detectNow()
				} else {
					val lat = body["lat"].str()?.toDoubleOrNull() ?: return err("Pick a place from the list")
					val lon = body["lon"].str()?.toDoubleOrNull() ?: return err("Pick a place from the list")
					val name = body["name"].str() ?: return err("Pick a place from the list")
					weather.location.setManual(app.thelauncher.weather.Place(lat, lon, name, "manual"))
				}
				runCatching { weather.refreshIfStale(force = true) }
				json(buildJsonObject { put("ok", true); put("name", weather.location.current()?.name.orEmpty()) })
			}
			req.method == "POST" && req.path == "/api/save" -> {
				val body = runCatching { Http.json.parseToJsonElement(req.body).jsonObject }.getOrNull() ?: return err("Bad request")
				val url = body["catalog_url"].str().orEmpty()
				if (url.isNotEmpty() && !url.startsWith("https://")) return err("The addon URL must start with https://")
				if (body.containsKey("badges_url")) {
					// A link, or the text of a pack.
					val link = body["badges_url"].str().orEmpty().removePrefix("\uFEFF").trim()
					if (link.isEmpty() || link == "-") config.set("badges_url", "")
					else if (link != config.badges) {
						if (!link.startsWith("https://") && !link.startsWith("{")) return err("The badge link must start with https://")
						val count = try {
							app.thelauncher.stream.BadgePack.check(this@SettingsActivity, link)
						} catch (e: kotlinx.coroutines.CancellationException) {
							throw e
						} catch (e: Exception) {
							return err("These badges can't be read. They must be a badge list (.json)")
						}
						if (count == 0) return err("This badge list has no pictures for quality or sound")
						config.set("badges_url", link)
					}
				}
				config.save(url, body["catalog_names"].str().orEmpty(), body["tmdb_key"].str())
				body["translator_key"].str()?.let { config.set("translator_key", it) }
				body["translator_region"].str()?.let { config.set("translator_region", it) }
				body["extra_addons"].str()?.let { text ->
					val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
					if (lines.any { !it.startsWith("https://") }) return err("Addon URLs must start with https://")
					config.set("extra_addons", lines.take(5).joinToString("\n"))
				} ?: run { if (body.containsKey("extra_addons")) config.set("extra_addons", "") }
				for (key in listOf("stream_addons", "subtitle_addons")) if (body.containsKey(key)) {
					// Stremio's "install" links start with stremio://; it's the same address.
					val lines = body[key].str().orEmpty().lines().map { it.trim().replace(Regex("^stremio://"), "https://") }.filter { it.isNotEmpty() }
					if (lines.any { !it.startsWith("https://") }) return err("Addon URLs must start with https://")
					config.set(key, lines.take(5).joinToString("\n"))
				}
				body["mdblist_key"].str()?.let { config.set("mdblist_key", if (it == "-") "" else it) }
				(body["extras"] as? JsonObject)?.forEach { (k, v) ->
					val value = (v as? JsonPrimitive)?.contentOrNull ?: return@forEach
					val fits = if (k in PAGE_EXTRAS) app.thelauncher.config.SettingsTable[k]?.clean(value) else null
					if (!fits.isNullOrEmpty()) config.set(k, fits)
				}
				body["screensaver_sources"].str()?.let { sources ->
					val picked = sources.split(',').map { it.trim() }.filter { it in app.thelauncher.screensaver.PhotoRepository.ALL }
					config.saveScreensaver(picked, body["screensaver_mix"].str() ?: "photos", body["unsplash_key"].str(), body["screensaver_seconds"].str(), body["screensaver_caption"].str())
				}
				// Show it right away: update this screen. The hero refetches by itself (it watches the config).
				kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { revision.value++ }
				json(buildJsonObject { put("ok", true) })
			}
			else -> SetupServer.Response(404, "text/plain", "Not found")
		}
	}

	private fun kotlinx.serialization.json.JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull?.trim()
}

/**
 * The side panel of setl settings and quick settings: Home stays visible, dimmed, behind it, and
 * rows glide into view. [onGone] once it has slid out.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SidePanel(
	open: Boolean,
	scroll: androidx.compose.foundation.ScrollState,
	glide: Glide,
	width: androidx.compose.ui.unit.Dp = 512.dp,
	onGone: () -> Unit,
	content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
	androidx.compose.runtime.CompositionLocalProvider(
		androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides NoAutoScroll,
		LocalGlide provides glide,
	) {
		app.thelauncher.designsystem.component.SlidingPanel(open, width, onGone = onGone) {
			Column(
				Modifier
					.fillMaxSize()
					.padding(horizontal = 24.dp)
					.onSizeChanged { glide.viewportPx = it.height }
					.verticalScroll(scroll)
					.padding(vertical = 24.dp)
					.onGloballyPositioned { glide.content = it },
				content = content,
			)
		}
	}
}

@Composable
internal fun rememberGlide(scroll: androidx.compose.foundation.ScrollState): Glide {
	val scope = rememberCoroutineScope()
	return remember(scroll) { Glide(scroll, scope) }
}

@Composable
internal fun Header(text: String) {
	BasicText(text, Modifier.padding(top = LauncherSpacing.Medium), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
}

/**
 * The white seat of a list. There is one, and it glides from row to row instead of going out here
 * and on there. It's drawn under the rows' words, on top of what they rest on, in the draw phase
 * only. A step that scrolls the list, or comes from elsewhere, lets it fade in where it lands.
 */
internal class Seat(private val scope: kotlinx.coroutines.CoroutineScope) {
	private val way = androidx.compose.animation.core.Animatable(1f)
	private val light = androidx.compose.animation.core.Animatable(0f)
	private var from = androidx.compose.ui.geometry.Rect.Zero
	private val rows = androidx.compose.runtime.mutableStateMapOf<Any, androidx.compose.ui.geometry.Rect>()
	private var owner by mutableStateOf<Any?>(null)
	private var job: Job? = null

	val taken: Boolean get() = owner != null
	/** The row that had it last, to go back to after the PIN. */
	var last: FocusRequester? = null
		private set

	private fun now(): androidx.compose.ui.geometry.Rect? {
		val to = rows[owner ?: return null] ?: return null
		return if (way.value >= 1f) to else androidx.compose.ui.geometry.lerp(from, to, way.value)
	}

	fun place(row: Any, bounds: androidx.compose.ui.geometry.Rect) { if (rows[row] != bounds) rows[row] = bounds }

	fun remove(row: Any) { rows.remove(row); if (owner === row) owner = null }

	fun take(row: Any, focus: FocusRequester, glides: Boolean) {
		if (owner === row) return
		val start = now()?.takeIf { glides && light.value > 0.5f }
		owner = row
		last = focus
		job?.cancel()
		job = scope.launch {
			val spec = androidx.compose.animation.core.tween<Float>(SEAT_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseOut)
			if (start != null) {
				from = start
				way.snapTo(0f)
				launch { light.animateTo(1f, spec) }
				way.animateTo(1f, spec)
			} else {
				way.snapTo(1f)
				light.snapTo(0f)
				light.animateTo(1f, spec)
			}
		}
	}

	/** Focus went somewhere without a seat of this list. A row that takes it right after still finds it here. */
	fun leave(row: Any) {
		if (owner !== row) return
		job?.cancel()
		job = scope.launch {
			androidx.compose.runtime.withFrameNanos { }
			light.animateTo(0f, androidx.compose.animation.core.tween(app.thelauncher.designsystem.LauncherMotion.FocusOut))
			owner = null
		}
	}

	fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope) = with(scope) {
		val corner = androidx.compose.ui.geometry.CornerRadius(app.thelauncher.designsystem.LauncherRadius.Button.toPx())
		rows.values.forEach { drawRoundRect(LauncherColors.OnPanel, it.topLeft, it.size, corner) }
		now()?.let { drawRoundRect(LauncherColors.White, it.topLeft, it.size, corner, alpha = light.value) }
	}
}

private val LocalSeat = androidx.compose.runtime.staticCompositionLocalOf<Seat?> { null }

/** Rows that share one [seat]. They must be direct children, since they report where they stand in it. */
@Composable
internal fun SeatList(seat: Seat, content: @Composable () -> Unit) {
	androidx.compose.runtime.CompositionLocalProvider(LocalSeat provides seat) {
		Column(Modifier.fillMaxWidth().drawBehind { seat.draw(this) }, verticalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) { content() }
	}
}

/** A row of a [SeatList]; [content] gets its ink: white at rest, black on the seat, at a strength. */
@Composable
internal fun SeatRow(focus: FocusRequester?, onClick: () -> Unit, content: @Composable (ink: (Float) -> Color, focused: Boolean) -> Unit) {
	val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
	val focused by interaction.collectIsFocusedAsState()
	val glide = LocalGlide.current
	val seat = LocalSeat.current
	val own = remember { FocusRequester() }
	val me = remember { Any() }
	val coords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
	LaunchedEffect(focused) {
		if (focused) seat?.take(me, focus ?: own, glides = glide?.reveal(coords[0]) != true) else seat?.leave(me)
	}
	androidx.compose.runtime.DisposableEffect(seat) { onDispose { seat?.remove(me) } }
	val black by androidx.compose.animation.core.animateFloatAsState(
		if (focused) 1f else 0f,
		androidx.compose.animation.core.tween(SEAT_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseOut),
		label = "ink",
	)
	Box(
		Modifier
			.onPlaced {
				coords[0] = it
				val at = it.positionInParent()
				seat?.place(me, androidx.compose.ui.geometry.Rect(at, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())))
			}
			.fillMaxWidth()
			.focusRequester(focus ?: own)
			.tvClickable(interaction, onClick = onClick)
			.padding(horizontal = 14.dp),
	) {
		content({ strength -> lerp(Color.White, Color.Black, black).copy(alpha = strength) }, focused)
	}
}

/** Name on the left, how it is set on the right; OK changes it. What it's for unfolds underneath on the seat. */
@Composable
internal fun SettingRow(title: String, value: String, hint: String? = null, focus: FocusRequester? = null, onFocused: ((Boolean) -> Unit)? = null, onClick: () -> Unit) {
	SeatRow(focus, onClick) { ink, on ->
		if (onFocused != null) androidx.compose.runtime.DisposableEffect(on) { onFocused(on); onDispose { onFocused(false) } }
		Column(Modifier.fillMaxWidth()) {
			Row(Modifier.fillMaxWidth().heightIn(min = LauncherSpacing.RowHeight), verticalAlignment = Alignment.CenterVertically) {
				BasicText(title, Modifier.weight(1f).padding(end = LauncherSpacing.Medium), style = LauncherType.Body, color = { ink(1f) })
				BasicText(value, style = LauncherType.Body, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = { ink(0.7f) })
			}
			if (hint != null) androidx.compose.animation.AnimatedVisibility(
				visible = on,
				enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(SEAT_MS)) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(SEAT_MS)),
				exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(SEAT_MS)) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(SEAT_MS / 2)),
			) {
				BasicText(hint, Modifier.padding(bottom = 12.dp), style = LauncherType.Label, color = { ink(0.7f) })
			}
		}
	}
}

private const val SEAT_MS = 260
private const val GLIDE_MS = 450

/** Turns off Compose's own jump-scroll to the focused item; [Glide] scrolls instead. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val NoAutoScroll = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
	override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

internal val LocalGlide = androidx.compose.runtime.staticCompositionLocalOf<Glide?> { null }

/**
 * Smooth, predictable scrolling for the settings panel (Apple TV style): the focused row glides
 * (~450 ms, eased) to just above the middle of the panel. Rows near the top glide all the way to
 * the top, so going back up always shows the title and the QR code in full.
 */
internal class Glide(private val scroll: androidx.compose.foundation.ScrollState, private val scope: kotlinx.coroutines.CoroutineScope) {
	var content: androidx.compose.ui.layout.LayoutCoordinates? = null
	var viewportPx = 0
	var headerPx = 0
	private var job: Job? = null

	/** True when the list has to move for it. */
	fun reveal(row: androidx.compose.ui.layout.LayoutCoordinates?): Boolean {
		val c = content ?: return false
		if (row == null || !row.isAttached || !c.isAttached || viewportPx == 0) return false
		val top = c.localPositionOf(row, Offset.Zero).y
		val height = row.size.height
		val target = if (top < headerPx + viewportPx * 0.35f) 0
		else (top + height / 2f - viewportPx * 0.45f).toInt()
		val clamped = target.coerceIn(0, scroll.maxValue)
		if (clamped == scroll.value) return false
		job?.cancel()
		job = scope.launch {
			scroll.animateScrollTo(clamped, androidx.compose.animation.core.tween(GLIDE_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseInOut))
		}
		return true
	}
}

/** QR code drawn as squares (no bitmap). Also used by the hero's "Open on your phone". */
@Composable
fun QrCode(text: String, modifier: Modifier) {
	val matrix: BitMatrix = remember(text) {
		QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
	}
	Canvas(modifier) {
		val cell = size.minDimension / matrix.width
		for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
			if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
		}
	}
}

/** No window animation: the panel slides in and out by itself. */
internal fun android.app.Activity.noWindowAnimation(open: Boolean) {
	if (android.os.Build.VERSION.SDK_INT >= 34) {
		overrideActivityTransition(if (open) android.app.Activity.OVERRIDE_TRANSITION_OPEN else android.app.Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
	} else {
		@Suppress("DEPRECATION") overridePendingTransition(0, 0)
	}
}
