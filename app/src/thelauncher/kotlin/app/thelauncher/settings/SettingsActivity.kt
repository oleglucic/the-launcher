package app.thelauncher.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import app.thelauncher.designsystem.frostedPanel
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.runtime.setValue
import app.thelauncher.designsystem.Durations
import app.thelauncher.designsystem.component.tvClickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.hero.HeroRepository
import app.thelauncher.net.Http
import app.thelauncher.progress.SimklRepository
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
import nl.ndat.tvlauncher.BuildConfig

/**
 * Launcher settings on the TV: a QR code + address for the phone setup page (served by the TV
 * itself while this screen is open), Simkl connect / sign out, current sources, About.
 */
/** On/off switches the phone page can change (validated in /api/save). */
private val PAGE_SWITCHES = setOf("service_slides", "watchlist_hero", "hide_seen", "time_of_day", "ps_nudge")

/** PIN being set from the PIN lock row: null = not setting, "" = first entry, else the first entry to confirm. */
private val pinFlow = androidx.compose.runtime.mutableStateOf<String?>(null)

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
	@Volatile private var manifestCache: Pair<String, String>? = null

	/** System blur behind this window is on right now (Android 12+, TV-dependent). */
	private val windowBlur = mutableStateOf(false)
	/** Our frosted glass fallback: the picture Home is showing, blurred. */
	private val frost = mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)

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

	override fun onCreate(savedInstanceState: Bundle?) {
		app.thelauncher.designsystem.L10n.init(this) // before anything reads the UI language
		super.onCreate(savedInstanceState)
		noWindowAnimation(open = true) // the panel slides in by itself
		app.thelauncher.diag.Diagnostics.init(applicationContext)
		app.thelauncher.diag.Diagnostics.count("settings_open")
		// Smoothness of this screen too (its own window), counted as "settings".
		jankStats = runCatching { androidx.metrics.performance.JankStats.createAndTrack(window) { app.thelauncher.diag.Diagnostics.frame(it.isJank) } }.getOrNull()
		hero.items // creates the shared hero repository, which refetches when settings change here
		panelWindow(windowBlur, frost)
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
				SettingsScreen(
					setupUrl = torBoxPin?.qrUrl ?: spotifyLogin.value ?: setupUrl.value,
					qrCaption = if (torBoxPin == null && spotifyLogin.value != null) "Scan to sign in to Spotify" else null,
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
					spotify = when {
						!spotify.available -> null
						spotifyConnected -> true
						else -> false
					},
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
					config = config,
					revision = revision.value,
					simkl = simklState,
					onSimkl = {
						when (simklState) {
							SimklState.SignedIn -> if (simkl.needsReconnect) {
								// Signed in before the launcher could send progress: once more, with permission.
								if (signIn?.isActive != true) signIn = lifecycleScope.launch { runCatching { simkl.signIn() } }
							} else simkl.signOut()
							else -> if (signIn?.isActive != true) signIn = lifecycleScope.launch { runCatching { simkl.signIn() } }
						}
					},
					windowBlur = windowBlur.value,
					frost = frost.value,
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

	private suspend fun handle(req: SetupServer.Request): SetupServer.Response {
		fun json(o: JsonObject, status: Int = 200) = SetupServer.Response(status, "application/json", o.toString())
		fun err(msg: String) = json(buildJsonObject { put("error", msg) }, 400)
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
			req.path == "/api/setup" -> SetupServer.Response(200, "application/json; charset=utf-8", app.thelauncher.config.SetupBackup.export(applicationContext))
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
						put("dock_position", if (config.dockBelowHero) "below" else "top")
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
					val allowed = k in PAGE_SWITCHES && value in setOf("on", "off") ||
						k == "spoiler_free" && value in setOf("on", "off") ||
						k == "hero_layout" && value in setOf("full", "classic") ||
						k == "dock_position" && value in setOf("top", "below") ||
						k == "settings_button" && value in setOf("panel", "settings") ||
						k == "play_button" && value in app.thelauncher.config.LauncherConfig.PLAY_BUTTON
					if (allowed) config.set(k, value)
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SettingsScreen(
	setupUrl: String?,
	qrCaption: String?,
	torBox: app.thelauncher.stream.TorBoxState,
	onTorBox: () -> Unit,
	spotify: Boolean?, // null = not in this build, false = not connected, true = connected
	onSpotify: () -> Unit,
	config: LauncherConfig,
	revision: Int,
	simkl: SimklState,
	onSimkl: () -> Unit,
	windowBlur: Boolean = false,
	frost: androidx.compose.ui.graphics.ImageBitmap? = null,
	onClose: () -> Unit = {},
) {
	val firstFocus = remember { FocusRequester() }
	val scroll = rememberScrollState()
	val context = androidx.compose.ui.platform.LocalContext.current
	val scope = rememberCoroutineScope()
	val glide = rememberGlide(scroll)
	// Slides in from the right edge (Google TV / tvOS side panels); Back slides it out first.
	val shown = remember { androidx.compose.animation.core.Animatable(0f) }
	var closing by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		runCatching { firstFocus.requestFocus() }
		shown.animateTo(1f, androidx.compose.animation.core.tween(SIDE_PANEL_IN_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseOut))
	}
	androidx.activity.compose.BackHandler(enabled = !closing) {
		closing = true
		scope.launch {
			shown.animateTo(0f, androidx.compose.animation.core.tween(SIDE_PANEL_OUT_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseInOut))
			onClose()
		}
	}
	var tick by remember { mutableIntStateOf(0) } // bumps when a row changed a setting
	val weatherRepo = remember { app.thelauncher.home.Repos.weather(context) }
	val weather by weatherRepo.weather.collectAsState()
	var detecting by remember { mutableStateOf(false) }
	// Re-read config whenever the phone saved something.
	val addon = remember(revision) { config.catalogManifestUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() ?: it } }
	val catalogs = remember(revision) { config.catalogNames.ifEmpty { listOf(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_all_catalogs)) }.joinToString(", ") }
	val tmdb = remember(revision) { config.hasOwnTmdbKey }

	// Right-side panel ([SidePanel], shared with Quick settings):
	// Home stays visible, dimmed, behind it. The activity window is translucent.
	SidePanel(shown, scroll, glide, windowBlur, frost) {
			Column(Modifier.onSizeChanged { glide.headerPx = it.height }) {
			BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.apps_launcher_settings), style = LauncherType.ScreenTitle, color = { LauncherColors.TextPrimary })
			Spacer(Modifier.height(LauncherSpacing.Large))
			// Phone setup: QR on the left, how-to on the right.
			Row(verticalAlignment = Alignment.CenterVertically) {
				Box(Modifier.size(132.dp).background(Color.White, LauncherShapes.Panel).padding(8.dp), contentAlignment = Alignment.Center) {
					if (setupUrl != null) QrCode(setupUrl, Modifier.fillMaxSize())
					else BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_no_network), style = LauncherType.Body, color = { Color.Black })
				}
				Spacer(Modifier.width(LauncherSpacing.Medium))
				Column {
					val pin = torBox as? app.thelauncher.stream.TorBoxState.Pin
					BasicText(if (pin != null) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.torbox_scan) else qrCaption ?: app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_set_up_from_your_phone), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
					BasicText(
						if (pin != null) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.torbox_or_code, pin.shortUrl, pin.code)
						else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_scan_on_the_same_wi),
						style = LauncherType.CardSubtitle,
						color = { LauncherColors.TextSecondary },
					)
					if (pin == null) setupUrl?.let {
						Spacer(Modifier.height(4.dp))
						BasicText(it.substringBefore("/?"), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
					}
				}
			}
			}
			Spacer(Modifier.height(LauncherSpacing.Large))
			Column(verticalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
					val reconnect = simkl == SimklState.SignedIn && app.thelauncher.home.Repos.simkl(context).needsReconnect
					Section("Simkl", when (simkl) {
						SimklState.Off -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_not_available_in_this_build)
						SimklState.SignedOut -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_not_connected_continue_watching_needs)
						is SimklState.Pin -> "Go to ${simkl.url.removePrefix("https://")} and enter ${simkl.code}"
						SimklState.SignedIn -> app.thelauncher.designsystem.L10n.tr(if (reconnect) nl.ndat.tvlauncher.R.string.simkl_reconnect_hint else nl.ndat.tvlauncher.R.string.settings_connected)
					}) {
						if (simkl != SimklState.Off) {
							PillButton(
								text = when (simkl) { SimklState.SignedIn -> app.thelauncher.designsystem.L10n.tr(if (reconnect) nl.ndat.tvlauncher.R.string.simkl_reconnect else nl.ndat.tvlauncher.R.string.settings_sign_out); is SimklState.Pin -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_waiting); else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_connect) },
								onClick = onSimkl,
								onImagery = false,
								modifier = Modifier.focusRequester(firstFocus),
							)
						}
					}
					Section("TorBox", app.thelauncher.designsystem.L10n.tr(when (torBox) {
						app.thelauncher.stream.TorBoxState.SignedOut -> nl.ndat.tvlauncher.R.string.torbox_signed_out
						is app.thelauncher.stream.TorBoxState.Pin -> nl.ndat.tvlauncher.R.string.torbox_waiting
						app.thelauncher.stream.TorBoxState.SignedIn -> nl.ndat.tvlauncher.R.string.torbox_signed_in
					})) {
						PillButton(
							text = app.thelauncher.designsystem.L10n.tr(when (torBox) {
								app.thelauncher.stream.TorBoxState.SignedOut -> nl.ndat.tvlauncher.R.string.settings_connect
								is app.thelauncher.stream.TorBoxState.Pin -> nl.ndat.tvlauncher.R.string.settings_cancel
								app.thelauncher.stream.TorBoxState.SignedIn -> nl.ndat.tvlauncher.R.string.torbox_sign_out_clear
							}),
							onClick = onTorBox,
							onImagery = false,
						)
					}
					if (spotify != null) {
						Section("Spotify", if (spotify) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_connected_up_next_shows_your) else if (qrCaption != null) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_scan_the_code_with_your) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_connect_to_show_up_next)) {
							PillButton(
								text = when { spotify -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_sign_out); qrCaption != null -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_cancel); else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_connect) },
								onClick = onSpotify,
								onImagery = false,
							)
						}
					}
					Section(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_top_picks), if (addon == null) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_no_addon_yet_add_one) else "$addon · $catalogs") {}
					Section("TMDB", if (tmdb) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_your_key_textless_backdrops_and) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_not_set_using_the_addon)) {}
					Section(
						app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_about),
						"The Launcher ${BuildConfig.VERSION_NAME}" +
							(app.thelauncher.update.Updater(LocalContextAsApp.current).readyVersion?.let { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_update_installs_when_you_open, it) } ?: app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_updates_itself)) +
							"\nBased on tv-launcher by Niels van Velzen (GPL-3.0)\n" +
							"This product uses the TMDB API but is not endorsed or certified by TMDB.\n" +
							"Streaming availability by JustWatch.",
					) {}

				// ---- Everything else, changed right here (OK steps through the values) ----
				key(revision, tick) {
					Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_home))
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_hero), if (config.fullScreenHero) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_full_screen) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_classic)) {
						config.set("hero_layout", if (config.fullScreenHero) "classic" else "full"); tick++
					}
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_dock), if (config.dockBelowHero) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_below_the_hero) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_top_bar)) {
						config.set("dock_position", if (config.dockBelowHero) "top" else "below"); tick++
					}
					if (torBox == app.thelauncher.stream.TorBoxState.SignedIn) {
						Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_player))
						// Steps through [values]; the first one is the default.
						@Composable fun choice(key: String, title: Int, values: List<String>, hint: Int? = null, label: (String) -> String) {
							val now = config.raw(key)?.takeIf { it in values } ?: values.first()
							SettingRow(app.thelauncher.designsystem.L10n.tr(title), label(now), hint = hint?.let { app.thelauncher.designsystem.L10n.tr(it) }) {
								config.set(key, values[(values.indexOf(now) + 1) % values.size]); tick++
							}
						}
						fun word(id: Int) = app.thelauncher.designsystem.L10n.tr(id)
						val lang = app.thelauncher.stream.Lang
						choice("audio_language", nl.ndat.tvlauncher.R.string.settings_audio_language, listOf("auto", "original") + lang.CHOICES, nl.ndat.tvlauncher.R.string.settings_audio_language_hint) {
							when (it) { "auto" -> word(nl.ndat.tvlauncher.R.string.settings_tv_language); "original" -> word(nl.ndat.tvlauncher.R.string.settings_original); else -> lang.name(it) ?: it }
						}
						choice("subtitles", nl.ndat.tvlauncher.R.string.player_subtitles, app.thelauncher.config.LauncherConfig.SUBTITLE_MODES, nl.ndat.tvlauncher.R.string.settings_subtitles_hint) {
							word(when (it) { "always" -> nl.ndat.tvlauncher.R.string.settings_always; "off" -> nl.ndat.tvlauncher.R.string.settings_off; else -> nl.ndat.tvlauncher.R.string.settings_when_needed })
						}
						if (config.subtitleMode != "off") {
							choice("subtitle_language", nl.ndat.tvlauncher.R.string.settings_subtitle_language, listOf("auto") + lang.CHOICES) { if (it == "auto") word(nl.ndat.tvlauncher.R.string.settings_tv_language) else lang.name(it) ?: it }
							choice("subtitle_size", nl.ndat.tvlauncher.R.string.settings_subtitle_size, listOf("normal", "large", "huge", "small")) { word(app.thelauncher.player.SIZES.getValue(it)) }
							choice("online_subtitles", nl.ndat.tvlauncher.R.string.settings_online_subtitles, listOf("on", "off"), nl.ndat.tvlauncher.R.string.settings_online_subtitles_hint) { word(if (it == "on") nl.ndat.tvlauncher.R.string.settings_on else nl.ndat.tvlauncher.R.string.settings_off) }
						}
						fun onOffWord(value: String) = word(if (value == "on") nl.ndat.tvlauncher.R.string.settings_on else nl.ndat.tvlauncher.R.string.settings_off)
						if (config.subtitleMode != "off" && config.raw("online_subtitles") != "off") choice("subtitle_sync", nl.ndat.tvlauncher.R.string.settings_subtitle_sync, listOf("on", "off"), nl.ndat.tvlauncher.R.string.settings_subtitle_sync_hint, ::onOffWord)
						choice("content_warning", nl.ndat.tvlauncher.R.string.settings_content_warning, listOf("on", "off"), nl.ndat.tvlauncher.R.string.settings_content_warning_hint, ::onOffWord)
						choice("seek_preview", nl.ndat.tvlauncher.R.string.settings_seek_preview, listOf("on", "off"), nl.ndat.tvlauncher.R.string.settings_seek_preview_hint, ::onOffWord)
						choice("skip_segments", nl.ndat.tvlauncher.R.string.settings_skip, app.thelauncher.config.LauncherConfig.SKIP_MODES, nl.ndat.tvlauncher.R.string.settings_skip_hint) {
							word(when (it) { "auto" -> nl.ndat.tvlauncher.R.string.settings_skip_auto; "off" -> nl.ndat.tvlauncher.R.string.settings_off; else -> nl.ndat.tvlauncher.R.string.settings_skip_ask })
						}
						choice("next_episode", nl.ndat.tvlauncher.R.string.settings_next_episode, listOf("on", "off")) { word(if (it == "on") nl.ndat.tvlauncher.R.string.settings_on else nl.ndat.tvlauncher.R.string.settings_off) }
						if (android.os.Build.VERSION.SDK_INT >= 31) choice("frame_rate", nl.ndat.tvlauncher.R.string.settings_frame_rate, listOf("auto", "force"), nl.ndat.tvlauncher.R.string.settings_frame_rate_hint) {
							word(if (it == "force") nl.ndat.tvlauncher.R.string.settings_always else nl.ndat.tvlauncher.R.string.settings_frame_rate_auto)
						}
						choice("better_stream", nl.ndat.tvlauncher.R.string.settings_better_stream, listOf("on", "off"), nl.ndat.tvlauncher.R.string.settings_better_stream_hint, ::onOffWord)
						choice("film_cut", nl.ndat.tvlauncher.R.string.settings_film_cut, listOf("usual", "extended"), nl.ndat.tvlauncher.R.string.settings_film_cut_hint) {
							word(if (it == "extended") nl.ndat.tvlauncher.R.string.cut_extended else nl.ndat.tvlauncher.R.string.cut_usual)
						}
						choice("file_facts", nl.ndat.tvlauncher.R.string.settings_file_facts, listOf("on", "off"), nl.ndat.tvlauncher.R.string.settings_file_facts_hint, ::onOffWord)
						val showAll = config.raw("show_all_streams") == "on"
						SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_all_streams), app.thelauncher.designsystem.L10n.tr(if (showAll) nl.ndat.tvlauncher.R.string.settings_on else nl.ndat.tvlauncher.R.string.settings_off), hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_all_streams_hint)) {
							config.set("show_all_streams", if (showAll) "off" else "on"); tick++
						}
						val tidy = config.raw("torbox_cleanup") == "on"
						SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_torbox_tidy), app.thelauncher.designsystem.L10n.tr(if (tidy) nl.ndat.tvlauncher.R.string.settings_on else nl.ndat.tvlauncher.R.string.settings_off), hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_torbox_tidy_hint)) {
							config.set("torbox_cleanup", if (tidy) "off" else "on"); tick++
						}
					}
					// On/off rows for the Home extras (off = no requests, nothing drawn).
					@Composable fun onOff(key: String, title: Int, hint: Int? = null) {
						val on = config.raw(key) != "off"
						SettingRow(app.thelauncher.designsystem.L10n.tr(title), if (on) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off), hint = hint?.let { app.thelauncher.designsystem.L10n.tr(it) }) {
							config.set(key, if (on) "off" else "on"); tick++
						}
					}
					onOff("search", nl.ndat.tvlauncher.R.string.search_title, nl.ndat.tvlauncher.R.string.settings_search_hint)
					if (config.search) onOff("library", nl.ndat.tvlauncher.R.string.settings_library, nl.ndat.tvlauncher.R.string.settings_library_hint)
					if (config.search && app.thelauncher.search.VoiceInput.available(context)) onOff("voice_search", nl.ndat.tvlauncher.R.string.settings_voice_search, nl.ndat.tvlauncher.R.string.settings_voice_search_hint)
					onOff("service_slides", nl.ndat.tvlauncher.R.string.settings_service_slides, nl.ndat.tvlauncher.R.string.settings_service_slides_hint)
					// The hero's play button: which app it opens first (OK steps through the three).
					if (!app.thelauncher.player.Playback.ready(context)) run {
						val order = app.thelauncher.config.LauncherConfig.PLAY_BUTTON
						val current = config.playButton
						val label = when (current) {
							"nuvio" -> nl.ndat.tvlauncher.R.string.settings_play_nuvio_first
							"nuvio_only" -> nl.ndat.tvlauncher.R.string.settings_play_nuvio_only
							else -> nl.ndat.tvlauncher.R.string.settings_play_service_first
						}
						SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_play_button), app.thelauncher.designsystem.L10n.tr(label), hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_play_button_hint)) {
							config.set("play_button", order[(order.indexOf(current) + 1) % order.size]); tick++
						}
					}
					onOff("watchlist_hero", nl.ndat.tvlauncher.R.string.settings_watchlist_hero)
					onOff("hide_seen", nl.ndat.tvlauncher.R.string.settings_hide_seen)
					onOff("time_of_day", nl.ndat.tvlauncher.R.string.settings_time_of_day, nl.ndat.tvlauncher.R.string.settings_time_of_day_hint)
					onOff("ps_nudge", nl.ndat.tvlauncher.R.string.settings_ps_nudge)
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_settings_button), if (config.settingsButtonPanel) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.quick_title) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.apps_tv_settings)) {
						config.set("settings_button", if (config.settingsButtonPanel) "settings" else "panel"); tick++
					}

					Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_weather))
					SettingRow(
						app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_location),
						when {
							detecting -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_detecting)
							weather == null -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_not_found_yet)
							else -> weather?.let { w -> w.place + when (w.placeSource) { "wifi" -> " · Wi-Fi"; "ip" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_approximate); "manual" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_set_by_you); else -> "" } }.orEmpty()
						},
						hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_ok_detects_again_to_pick),
					) {
						if (!detecting) scope.launch {
							detecting = true
							runCatching {
								weatherRepo.location.clearManual()
								weatherRepo.location.detectNow()
								weatherRepo.refreshIfStale(force = true)
							}
							detecting = false
						}
					}

					// Apps hidden from All apps (hold OK on an app → Hide). OK shows one again.
					val hidden = remember(tick) { app.thelauncher.apps.HiddenApps.keys(context).sortedBy { app.thelauncher.apps.HiddenApps.label(context, it).lowercase() } }
					if (hidden.isNotEmpty()) {
						Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_hidden_apps))
						hidden.forEach { key ->
							SettingRow(app.thelauncher.apps.HiddenApps.label(context, key), app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_show_again)) {
								app.thelauncher.apps.HiddenApps.show(context, key); tick++
							}
						}
					}

					Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_continue_watching))
					onOff("episode_pictures", nl.ndat.tvlauncher.R.string.settings_episode_pictures, nl.ndat.tvlauncher.R.string.settings_episode_pictures_hint)
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_spoiler_free), if (config.spoilerFree) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off), hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_spoiler_free_hint)) {
						config.set(app.thelauncher.config.LauncherConfig.KEY_SPOILER_FREE, if (config.spoilerFree) "off" else "on"); tick++
					}
					// Shows hidden from Continue watching (hold OK on a card → Hide this show).
					val hiddenShows = remember(tick) { app.thelauncher.progress.HiddenProgress.hiddenShows(context) }
					if (hiddenShows.isNotEmpty()) {
						Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_hidden_shows))
						hiddenShows.forEach { title ->
							SettingRow(title.replaceFirstChar { it.titlecase() }, app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_show_again)) {
								app.thelauncher.progress.HiddenProgress.showAgain(context, title); tick++
							}
						}
					}

					Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_screensaver))
					val sources = config.screensaverSources
					fun toggle(source: String) {
						val next = if (source in sources) sources - source else sources + source
						config.set("screensaver_sources", next.joinToString(",")); tick++
					}
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_show), when (config.screensaverMix) { "both" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_photos_and_movie_art); "movies" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_movie_art); else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_photos) }) {
						config.set("screensaver_mix", when (config.screensaverMix) { "photos" -> "both"; "both" -> "movies"; else -> "photos" }); tick++
					}
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_bing_photos), if ("bing" in sources) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off)) { toggle("bing") }
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_wikimedia_picture_of_the_day), if ("wikimedia" in sources) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off)) { toggle("wikimedia") }
					SettingRow(
						"Unsplash",
						when { config.unsplashKey == null -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_needs_a_key_phone_page); "unsplash" in sources -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on); else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off) },
					) { if (config.unsplashKey != null) toggle("unsplash") }
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_each_image), Durations.seconds(config.screensaverSeconds)) {
						val steps = listOf(30, 60, 120, 300)
						val next = steps.firstOrNull { it > config.screensaverSeconds } ?: steps.first()
						config.set("screensaver_seconds", next.toString()); tick++
					}
					SettingRow(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_place_and_credit), if (config.screensaverCaption == "brief") app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_a_few_seconds) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_always)) {
						config.set("screensaver_caption", if (config.screensaverCaption == "brief") "always" else "brief"); tick++
					}

					Header(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_privacy))
					val reportsOn = app.thelauncher.diag.Reports.enabled(context)
					SettingRow(
						app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_send_anonymous_reports),
						when {
							!app.thelauncher.diag.Reports.available -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_not_set_up_in_this)
							reportsOn -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on)
							else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off)
						},
						hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_crashes_and_a_daily_summary),
					) {
						if (app.thelauncher.diag.Reports.available) { app.thelauncher.diag.Reports.setEnabled(context, !reportsOn); tick++ }
					}

					// Optional PIN for this screen (guest / kids TVs); also hides Hide and Uninstall in All apps.
					val pinOn = remember(tick, revision) { app.thelauncher.lock.PinLock.isSet(context) }
					SettingRow(
						app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.pin_lock),
						if (pinOn) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off),
						hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.pin_hint),
					) {
						if (pinOn) { app.thelauncher.lock.PinLock.clear(context); tick++ } else pinFlow.value = ""
					}

					// Quick settings shows which Wi-Fi / Bluetooth device: needs Android permissions, asked here only.
					val names = remember(tick, revision) { QuickStatus.namesAllowed(context) }
					SettingRow(
						app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_quick_names),
						if (names) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off),
						hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_quick_names_hint),
					) {
						val activity = context as? android.app.Activity
						if (!names) activity?.requestPermissions(QuickStatus.NAME_PERMISSIONS, 21)
						else runCatching {
							context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
						}
					}

					// TizenTube as YouTube: name, logo, banner, and the remote's YouTube button.
					val tizenTube = remember { runCatching { context.packageManager.getPackageInfo(app.thelauncher.icons.IconDatabase.TIZENTUBE, 0) }.isSuccess }
					if (tizenTube) {
						Header("YouTube")
						val camouflage = config.tizenTubeAsYouTube
						SettingRow(
							app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_show_tizentube_as_youtube),
							if (camouflage) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_off),
							hint = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_youtube_s_name_logo_and),
						) {
							val on = !camouflage
							config.set(app.thelauncher.config.LauncherConfig.KEY_YT_CAMOUFLAGE, if (on) "on" else "off")
							app.thelauncher.icons.IconDatabase.tizenTubeAsYouTube = on
							app.thelauncher.apps.Banners.forget(app.thelauncher.icons.IconDatabase.TIZENTUBE)
							app.thelauncher.keys.KeyRemap.setOn(context, on)
							tick++
						}
						if (camouflage) {
							val remap = app.thelauncher.keys.KeyRemap
							val remapOn = remember(tick) { remap.isOn(context) }
							val learning = remember(tick) { remap.isLearning(context) }
							// The service writes the learned key; show it as soon as it does.
							androidx.compose.runtime.DisposableEffect(Unit) {
								val prefs = context.getSharedPreferences("config", android.content.Context.MODE_PRIVATE)
								val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> tick++ }
								prefs.registerOnSharedPreferenceChangeListener(listener)
								onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
							}
							SettingRow(
								app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_youtube_button),
								when {
									!remapOn -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_needs_permission)
									learning -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_press_it_now)
									else -> remap.keyName(context) ?: app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_not_learned_yet)
								},
								hint = if (!remapOn) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_ok_opens_accessibility_switch_on) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_ok_then_press_the_youtube),
							) {
								when {
									!remapOn && !remap.setOn(context, true) -> remap.openSystemSettings(context)
									learning -> remap.stopLearning(context)
									else -> remap.startLearning(context)
								}
								tick++
							}
						}
					}
				}
			}
		}
}

/**
 * The right-side panel shared by Launcher settings and Quick settings (tvOS Control Center /
 * Google TV panels): Home stays visible and dimmed behind it, the panel slides in from the edge,
 * frosted over the system blur or our blurred copy of Home's picture, and rows glide into view.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SidePanel(
	shown: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
	scroll: androidx.compose.foundation.ScrollState,
	glide: Glide,
	windowBlur: Boolean,
	frost: androidx.compose.ui.graphics.ImageBitmap?,
	width: androidx.compose.ui.unit.Dp = 560.dp,
	content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
	androidx.compose.runtime.CompositionLocalProvider(
		androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides NoAutoScroll,
		LocalGlide provides glide,
	) {
	Box(Modifier.fillMaxSize()) {
		// Dim behind the panel: softer when the system blurs Home, stronger when it doesn't.
		Box(
			Modifier
				.fillMaxSize()
				.graphicsLayer { alpha = shown.value }
				.background(Color.Black.copy(alpha = if (windowBlur) 0.3f else 0.55f)),
		)
		Column(
			Modifier
				.align(Alignment.CenterEnd)
				.fillMaxHeight()
				.width(width)
				.graphicsLayer {
					translationX = (1f - shown.value) * (size.width + 24.dp.toPx())
					alpha = 0.4f + 0.6f * shown.value
				}
				.padding(24.dp)
				.shadow(32.dp, LauncherShapes.Panel, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
				// Lighter over the system blur; else our frosted copy of Home's picture; else flat and dense.
				.then(
					if (windowBlur) Modifier.background(Color(0x99141517), LauncherShapes.Panel)
					else Modifier.frostedPanel(frost, Color(0x99141517), Color(0xEB141517), app.thelauncher.designsystem.LauncherRadius.Panel),
				)
				.padding(28.dp)
				.onSizeChanged { glide.viewportPx = it.height }
				.verticalScroll(scroll)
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
	Spacer(Modifier.height(LauncherSpacing.Medium))
	BasicText(text, style = LauncherType.Label, color = { LauncherColors.TextTertiary })
}

/**
 * tvOS-style row: name left, value right; OK changes it. Focused = white, black text, a touch
 * larger; the change eases over ~200 ms instead of flipping, and the hint unfolds below.
 */
@Composable
internal fun SettingRow(title: String, value: String, hint: String? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
	val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
	val focused by interaction.collectIsFocusedAsState()
	val glide = LocalGlide.current
	var coords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
	LaunchedEffect(focused) { if (focused) glide?.reveal(coords) }
	val spec = androidx.compose.animation.core.tween<Color>(ROW_FOCUS_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseOut)
	val bg by androidx.compose.animation.animateColorAsState(if (focused) LauncherColors.White else LauncherColors.Tile, spec, label = "rowBg")
	val fg by androidx.compose.animation.animateColorAsState(if (focused) LauncherColors.OnFocus else LauncherColors.TextPrimary, spec, label = "rowFg")
	val valueColor by androidx.compose.animation.animateColorAsState(if (focused) LauncherColors.OnFocus else LauncherColors.TextSecondary, spec, label = "rowValue")
	val scale by androidx.compose.animation.core.animateFloatAsState(
		if (focused) 1.02f else 1f,
		androidx.compose.animation.core.tween(ROW_FOCUS_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseOut),
		label = "rowScale",
	)
	Column(
		modifier
			.onGloballyPositioned { coords = it }
			.fillMaxWidth()
			.graphicsLayer { scaleX = scale; scaleY = scale }
			.background(bg, LauncherShapes.Button)
			.tvClickable(interaction, onClick = onClick)
			.padding(horizontal = 14.dp, vertical = 10.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			BasicText(title, Modifier.weight(1f), style = LauncherType.Body, color = { fg })
			BasicText(value, style = LauncherType.Body, color = { valueColor })
		}
		if (hint != null) {
			androidx.compose.animation.AnimatedVisibility(
				visible = focused,
				enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(ROW_FOCUS_MS + 60)) +
					androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(ROW_FOCUS_MS + 60)),
				exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(ROW_FOCUS_MS)) +
					androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(ROW_FOCUS_MS / 2)),
			) {
				BasicText(hint, Modifier.padding(top = 2.dp), style = LauncherType.Label, color = { fg.copy(alpha = 0.7f) })
			}
		}
	}
}

@Composable
private fun Section(title: String, text: String, action: @Composable () -> Unit) {
	val glide = LocalGlide.current
	var coords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
	Tile(
		Modifier
			.fillMaxWidth()
			.onGloballyPositioned { coords = it }
			.onFocusChanged { if (it.hasFocus) glide?.reveal(coords) },
	) {
		Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f)) {
				BasicText(title, style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
				Spacer(Modifier.height(2.dp))
				BasicText(text, style = LauncherType.CardSubtitle.copy(fontSize = LauncherType.Body.fontSize * 0.85f), color = { LauncherColors.TextSecondary })
			}
			action()
		}
	}
}

/** Panel slide in/out timings, shared with Quick settings. */
internal const val SIDE_PANEL_IN_MS = 380
internal const val SIDE_PANEL_OUT_MS = 260
private const val ROW_FOCUS_MS = 200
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

	fun reveal(row: androidx.compose.ui.layout.LayoutCoordinates?) {
		val c = content ?: return
		if (row == null || !row.isAttached || !c.isAttached || viewportPx == 0) return
		val top = c.localPositionOf(row, Offset.Zero).y
		val height = row.size.height
		val target = if (top < headerPx + viewportPx * 0.35f) 0
		else (top + height / 2f - viewportPx * 0.45f).toInt()
		val clamped = target.coerceIn(0, scroll.maxValue)
		if (clamped == scroll.value) return
		job?.cancel()
		job = scope.launch {
			scroll.animateScrollTo(clamped, androidx.compose.animation.core.tween(GLIDE_MS, easing = app.thelauncher.designsystem.LauncherMotion.EaseInOut))
		}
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

/** Application context for small reads in composition. */
private object LocalContextAsApp {
	val current: android.content.Context
		@Composable get() = androidx.compose.ui.platform.LocalContext.current.applicationContext
}

/**
 * Window setup shared by the side panels: system blur behind the window where the TV supports
 * it (Android 12+; many TVs don't). Google's guidance: listen for changes (battery saver, video
 * modes can turn it off) and keep two looks. Otherwise (and on Android 11) our own frosted glass
 * from the picture Home is showing.
 */
internal fun androidx.activity.ComponentActivity.panelWindow(
	windowBlur: androidx.compose.runtime.MutableState<Boolean>,
	frost: androidx.compose.runtime.MutableState<androidx.compose.ui.graphics.ImageBitmap?>,
) {
	if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
		window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
		window.attributes = window.attributes.apply { blurBehindRadius = 48 }
		getSystemService(android.view.WindowManager::class.java)?.addCrossWindowBlurEnabledListener(mainExecutor) { enabled ->
			windowBlur.value = enabled
		}
	}
	val activity = this
	app.thelauncher.designsystem.HomeBackdrop.url?.let { url ->
		lifecycleScope.launch { frost.value = runCatching { app.thelauncher.designsystem.Frost.blurred(activity, url) }.getOrNull() }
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
