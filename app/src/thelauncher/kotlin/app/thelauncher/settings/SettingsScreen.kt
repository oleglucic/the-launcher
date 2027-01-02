package app.thelauncher.settings

import androidx.compose.ui.draw.drawBehind
import app.thelauncher.update.Updater
import app.thelauncher.update.UpdateLook
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.Durations
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.progress.SimklState
import app.thelauncher.stream.Lang
import app.thelauncher.stream.TorBoxState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.BuildConfig
import nl.ndat.tvlauncher.R

/** What the accounts look like right now, and what OK does to them. */
internal class Accounts(
	val simkl: SimklState,
	val onSimkl: () -> Unit,
	val torBox: TorBoxState,
	val onTorBox: () -> Unit,
	/** null: not in this build. */
	val spotify: Boolean?,
	val spotifyLogin: Boolean,
	val onSpotify: () -> Unit,
)

private enum class Group(val title: Int, val icon: () -> ImageVector) {
	ACCOUNTS(R.string.group_accounts, { LauncherIcons.Person }),
	HOME(R.string.settings_home, { LauncherIcons.Home }),
	WATCHING(R.string.group_watching, { LauncherIcons.Play }),
	SCREENSAVER(R.string.settings_screensaver, { LauncherIcons.Screensaver }),
	REMOTE(R.string.group_remote, { LauncherIcons.Input }),
	TV(R.string.group_tv, { LauncherIcons.LiveTv }),
}

/**
 * Six groups on one screen, each saying how it is set. OK opens a group in the same panel, Back
 * returns to the six. What a group says is read from the real settings, two facts at most.
 *
 * Diagnostics: settings_open, settings_group:<name>, setting:<key> on every change.
 */
@Composable
internal fun SettingsScreen(
	config: LauncherConfig,
	accounts: Accounts,
	/** The code to scan: this TV's own setup page, or a service's sign-in while one is running. */
	qr: String?,
	/** Bumps when the phone saved something. */
	revision: Int,
	pinOpen: Boolean,
	onPin: () -> Unit,
	onFirstEvening: () -> Unit,
	onClose: () -> Unit,
) {
	val scroll = rememberScrollState()
	val glide = rememberGlide(scroll)
	val scope = rememberCoroutineScope()
	val seat = remember { Seat(scope) }
	var open by remember { mutableStateOf(true) }
	var group by remember { mutableStateOf<Group?>(null) }
	var last by remember { mutableStateOf(Group.ACCOUNTS) }
	var tick by remember { mutableIntStateOf(0) }
	val first = remember(group) { FocusRequester() }
	var sizing by remember { mutableStateOf(false) }
	val rows = remember(tick, revision, group) { Rows(config, first, { sizing = it }) { tick++ } }

	BackHandler(enabled = open) { if (group != null) group = null else open = false }
	// Another set of rows: the seat starts anew on the first one (or on the group you came from).
	LaunchedEffect(group) {
		scroll.scrollTo(0)
		withFrameNanos { }
		runCatching { first.requestFocus() }
	}
	// The PIN is closed again, or the row you were on is gone: the seat doesn't get lost.
	LaunchedEffect(pinOpen, tick) {
		if (pinOpen) return@LaunchedEffect
		withFrameNanos { }
		withFrameNanos { }
		if (!seat.taken) if (runCatching { seat.last?.requestFocus() ?: false }.getOrDefault(false) != true) runCatching { first.requestFocus() }
	}
	val shown = remember(group) { androidx.compose.animation.core.Animatable(0f) }
	LaunchedEffect(shown) { shown.animateTo(1f, androidx.compose.animation.core.tween(LauncherMotion.MenuIn, easing = LauncherMotion.EaseOut)) }

	Box(Modifier.fillMaxSize()) {
	SidePanel(open, scroll, glide, onGone = onClose) {
		Column(Modifier.graphicsLayer { alpha = shown.value }) {
			val now = group
			BasicText(
				L10n.tr(now?.title ?: R.string.apps_launcher_settings),
				Modifier.onSizeChanged { glide.headerPx = it.height },
				style = LauncherType.ScreenTitle,
				color = { LauncherColors.TextPrimary },
			)
			Spacer(Modifier.height(LauncherSpacing.Large))
			// While you sign in somewhere, its code is the first thing on the page.
			if (now == Group.ACCOUNTS && (accounts.torBox is TorBoxState.Pin || accounts.spotifyLogin)) SignInCode(qr, accounts.torBox as? TorBoxState.Pin)
			SeatList(seat) {
				when (now) {
					null -> Group.entries.forEach { g ->
						GroupRow(L10n.tr(g.title), rows.state(g, accounts), g.icon(), if (g == last) first else null) {
							Diagnostics.count("settings_group:" + g.name.lowercase())
							last = g
							group = g
						}
					}
					Group.ACCOUNTS -> rows.AccountRows(accounts)
					Group.HOME -> rows.HomeRows()
					Group.WATCHING -> rows.WatchingRows()
					Group.SCREENSAVER -> rows.ScreensaverRows()
					Group.REMOTE -> rows.RemoteRows()
					Group.TV -> rows.TvRows(onPin, onFirstEvening)
				}
			}
			if (now == null) PhoneCode(qr)
		}
	}
	SizeSample(sizing && open, remember(tick, revision) { config.subtitleScale })
	}
}

/** The size as it will be in a film, at its real place. What lies under it is dimmed, so it can be read. */
@Composable
private fun SizeSample(shown: Boolean, scale: Float) {
	val dim by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f, androidx.compose.animation.core.tween(240), label = "sample")
	Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim }.drawBehind {
		if (dim > 0f) drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Black.copy(alpha = 0.92f), 1f to Color.Black, startY = size.height - 190.dp.toPx()), topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - 190.dp.toPx()))
	})
	app.thelauncher.player.SubtitleLine(if (shown) app.thelauncher.player.LineLook(listOf(app.thelauncher.player.sample()), 0, 0, scale) else null, Modifier.fillMaxSize())
}

/** The phone page's code, small, under the groups. */
@Composable
private fun PhoneCode(url: String?) {
	Spacer(Modifier.height(LauncherSpacing.Large))
	Row(verticalAlignment = Alignment.CenterVertically) {
		Box(Modifier.size(78.dp).background(Color.White, LauncherShapes.Card).padding(5.dp), contentAlignment = Alignment.Center) {
			if (url != null) QrCode(url, Modifier.fillMaxSize())
			else BasicText(L10n.tr(R.string.settings_no_network), style = LauncherType.Label, color = { Color.Black })
		}
		Spacer(Modifier.width(LauncherSpacing.Medium))
		Column {
			BasicText(L10n.tr(R.string.settings_set_up_from_your_phone), style = LauncherType.CardTitle, color = { LauncherColors.TextPrimary })
			BasicText(L10n.tr(R.string.settings_scan_on_the_same_wi), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			url?.let { BasicText(it.substringBefore("/?"), style = LauncherType.Label, color = { LauncherColors.TextTertiary }) }
		}
	}
}

@Composable
private fun SignInCode(url: String?, pin: TorBoxState.Pin?) {
	Row(Modifier.padding(bottom = LauncherSpacing.Large), verticalAlignment = Alignment.CenterVertically) {
		Box(Modifier.size(132.dp).background(Color.White, LauncherShapes.Card).padding(8.dp)) { if (url != null) QrCode(url, Modifier.fillMaxSize()) }
		Spacer(Modifier.width(LauncherSpacing.Large))
		Column {
			BasicText(L10n.tr(if (pin != null) R.string.torbox_scan else R.string.settings_scan_the_code_with_your), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
			if (pin != null) BasicText(L10n.tr(R.string.torbox_or_code, pin.shortUrl, pin.code), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
		}
	}
}

/** The rows of every group. Made anew after each change, so everything on screen is read again. */
internal class Rows(private val config: LauncherConfig, private val first: FocusRequester, private val sizing: (Boolean) -> Unit, private val changed: () -> Unit) {
	private fun word(id: Int) = L10n.tr(id)
	private fun onOff(on: Boolean) = word(if (on) R.string.settings_on else R.string.settings_off)

	private fun set(key: String, value: String) {
		config.set(key, value)
		Diagnostics.count("setting:$key")
		changed()
	}

	/** Steps through [values]; the first one is the default. */
	@Composable
	private fun Choice(key: String, title: Int, values: List<String>, hint: Int? = null, focus: FocusRequester? = null, onFocused: ((Boolean) -> Unit)? = null, label: (String) -> String) {
		val now = config.raw(key)?.takeIf { it in values } ?: values.first()
		SettingRow(word(title), label(now), hint = hint?.let(::word), focus = focus, onFocused = onFocused) { set(key, values[(values.indexOf(now) + 1) % values.size]) }
	}

	@Composable
	private fun Switch(key: String, title: Int, hint: Int? = null, default: Boolean = true, focus: FocusRequester? = null) =
		Choice(key, title, if (default) listOf("on", "off") else listOf("off", "on"), hint, focus) { onOff(it == "on") }

	/** What a group says under its name. */
	fun state(group: Any, accounts: Accounts): String = when (group as Group) {
		Group.ACCOUNTS -> listOfNotNull(
			"Simkl".takeIf { accounts.simkl == SimklState.SignedIn },
			"TorBox".takeIf { accounts.torBox == TorBoxState.SignedIn },
			"Spotify".takeIf { accounts.spotify == true },
		).let { names ->
			when {
				names.isEmpty() -> word(R.string.state_nothing_connected)
				names.size > 2 -> L10n.tr(R.string.state_connected_more, names.first(), names.size - 1)
				else -> names.joinToString(" · ")
			}
		}
		Group.HOME -> listOf(
			word(if (config.fullScreenHero) R.string.settings_full_screen else R.string.settings_classic),
			word(if (config.eveningLight) R.string.state_light_on else R.string.state_light_off),
		).joinToString(" · ")
		Group.WATCHING -> if (accounts.torBox != TorBoxState.SignedIn) word(R.string.state_needs_torbox) else listOf(
			audio(config.raw("audio_language") ?: "auto"),
			config.quietFrom?.let { L10n.tr(R.string.state_quiet_from, clock(it)) } ?: word(R.string.state_quiet_off),
		).joinToString(" · ")
		Group.SCREENSAVER -> mix(config.screensaverMix) + " · " + L10n.tr(R.string.state_each, Durations.seconds(config.screensaverSeconds))
		Group.REMOTE -> L10n.tr(R.string.state_button_opens, word(if (config.settingsButtonPanel) R.string.quick_title else R.string.apps_tv_settings))
		Group.TV -> "setl ${BuildConfig.VERSION_NAME}" + if (pinSet) " · " + word(R.string.state_pin_on) else ""
	}

	private val pinSet: Boolean get() = runCatching { app.thelauncher.lock.PinLock.isSet(org.koin.core.context.GlobalContext.get().get<Context>()) }.getOrDefault(false)

	private fun clock(hour: Int) = "%02d:00".format(java.util.Locale.ROOT, hour % 24)
	private fun audio(value: String) = when (value) { "auto" -> word(R.string.settings_tv_language); "original" -> word(R.string.settings_original); else -> Lang.name(value) ?: value }
	private fun mix(value: String) = word(when (value) { "both" -> R.string.settings_photos_and_movie_art; "movies" -> R.string.settings_movie_art; else -> R.string.settings_photos })

	/** An account: OK connects; signing out asks for a second OK, since one press too many is easily made. */
	@Composable
	private fun Account(name: String, connected: Boolean, value: String, hint: String, out: Int = R.string.settings_sign_out, focus: FocusRequester? = null, onClick: () -> Unit) {
		var sure by remember { mutableStateOf(false) }
		LaunchedEffect(sure) { if (sure) { delay(5_000); sure = false } }
		SettingRow(name, if (sure) L10n.tr(R.string.state_ok_again, word(out)) else value, hint = hint, focus = focus) {
			if (connected && !sure) sure = true else { sure = false; onClick() }
		}
	}

	@Composable
	fun AccountRows(a: Accounts) {
		val context = LocalContext.current
		val reconnect = a.simkl == SimklState.SignedIn && Repos.simkl(context).needsReconnect
		val simkl = a.simkl
		Account(
			"Simkl", connected = simkl == SimklState.SignedIn && !reconnect,
			value = when (simkl) {
				SimklState.Off -> word(R.string.settings_not_available_in_this_build)
				SimklState.SignedOut -> word(R.string.settings_connect)
				is SimklState.Pin -> simkl.code
				SimklState.SignedIn -> word(if (reconnect) R.string.simkl_reconnect else R.string.settings_connected)
			},
			hint = when (simkl) {
				is SimklState.Pin -> L10n.tr(R.string.simkl_enter_code, simkl.url.removePrefix("https://"), simkl.code)
				SimklState.SignedIn -> word(if (reconnect) R.string.simkl_reconnect_hint else R.string.simkl_hint)
				else -> word(R.string.simkl_hint)
			},
			focus = first,
		) { if (simkl != SimklState.Off) a.onSimkl() }
		Account(
			"TorBox", connected = a.torBox == TorBoxState.SignedIn,
			value = word(when (a.torBox) { TorBoxState.SignedOut -> R.string.settings_connect; is TorBoxState.Pin -> R.string.settings_waiting; TorBoxState.SignedIn -> R.string.settings_connected }),
			hint = word(when (a.torBox) { TorBoxState.SignedOut -> R.string.torbox_signed_out; is TorBoxState.Pin -> R.string.torbox_waiting; TorBoxState.SignedIn -> R.string.torbox_signed_in }),
			out = R.string.torbox_sign_out_clear,
			onClick = a.onTorBox,
		)
		if (a.spotify != null) Account(
			"Spotify", connected = a.spotify,
			value = word(when { a.spotify -> R.string.settings_connected; a.spotifyLogin -> R.string.settings_waiting; else -> R.string.settings_connect }),
			hint = word(if (a.spotify) R.string.settings_connected_up_next_shows_your else R.string.settings_connect_to_show_up_next),
			onClick = a.onSpotify,
		)
		Header(word(R.string.group_sources))
		val addon = config.catalogManifestUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() ?: it }
		SettingRow(word(R.string.settings_top_picks), addon ?: "Cinemeta", hint = config.catalogNames.ifEmpty { listOf(word(R.string.settings_all_catalogs)) }.joinToString(", ") + "\n" + word(R.string.settings_change_on_phone)) {}
		SettingRow("TMDB", word(if (config.hasOwnTmdbKey) R.string.state_your_key else R.string.settings_needs_a_key_phone_page), hint = word(if (config.hasOwnTmdbKey) R.string.settings_your_key_textless_backdrops_and else R.string.settings_not_set_using_the_addon)) {}
		if (a.torBox == TorBoxState.SignedIn) {
			Switch("file_facts", R.string.settings_file_facts, R.string.settings_file_facts_hint)
			Switch("show_all_streams", R.string.settings_all_streams, R.string.settings_all_streams_hint, default = false)
			Switch("torbox_cleanup", R.string.settings_torbox_tidy, R.string.settings_torbox_tidy_hint, default = false)
		}
	}

	@Composable
	fun HomeRows() {
		val context = LocalContext.current
		Choice("hero_layout", R.string.settings_hero, listOf("full", "classic"), focus = first) { word(if (it == "full") R.string.settings_full_screen else R.string.settings_classic) }
		Switch("evening_light", R.string.evening_light, R.string.evening_light_hint)
		Location(context)

		Header(word(R.string.group_titles))
		if (app.thelauncher.player.Playback.ready(context)) Switch("home_badges", R.string.home_badges, R.string.home_badges_hint)
		Switch("service_slides", R.string.settings_service_slides, R.string.settings_service_slides_hint)
		Switch("watchlist_hero", R.string.settings_watchlist_hero)
		Switch("hide_seen", R.string.settings_hide_seen)
		Switch("time_of_day", R.string.settings_time_of_day, R.string.settings_time_of_day_hint)
		// Which app the play button opens; with our own player it's always ours.
		if (!app.thelauncher.player.Playback.ready(context)) {
			val order = LauncherConfig.PLAY_BUTTON
			val current = config.playButton
			SettingRow(word(R.string.settings_play_button), word(when (current) { "nuvio" -> R.string.settings_play_nuvio_first; "nuvio_only" -> R.string.settings_play_nuvio_only; else -> R.string.settings_play_service_first }), hint = word(R.string.settings_play_button_hint)) {
				set("play_button", order[(order.indexOf(current) + 1) % order.size])
			}
		}

		Header(word(R.string.progress_continue_watching))
		Switch("episode_pictures", R.string.settings_episode_pictures, R.string.settings_episode_pictures_hint)
		Switch(LauncherConfig.KEY_SPOILER_FREE, R.string.settings_spoiler_free, R.string.settings_spoiler_free_hint, default = false)

		Header(word(R.string.search_title))
		Switch("search", R.string.search_title, R.string.settings_search_hint)
		if (config.search) Switch("library", R.string.settings_library, R.string.settings_library_hint)

		// What you hid with a long press comes back from here.
		val hidden = app.thelauncher.apps.HiddenApps.keys(context).map { it to app.thelauncher.apps.HiddenApps.label(context, it) }.sortedBy { it.second.lowercase() }
		if (hidden.isNotEmpty()) Header(word(R.string.settings_hidden_apps))
		hidden.forEach { (key, label) ->
			androidx.compose.runtime.key(key) { SettingRow(label, word(R.string.settings_show_again)) { app.thelauncher.apps.HiddenApps.show(context, key); changed() } }
		}
		val shows = app.thelauncher.progress.HiddenProgress.hiddenShows(context)
		if (shows.isNotEmpty()) Header(word(R.string.settings_hidden_shows))
		shows.forEach { title ->
			androidx.compose.runtime.key(title) { SettingRow(title.replaceFirstChar { it.titlecase() }, word(R.string.settings_show_again)) { app.thelauncher.progress.HiddenProgress.showAgain(context, title); changed() } }
		}
	}

	@Composable
	private fun Location(context: Context) {
		val repo = remember { Repos.weather(context) }
		val weather by repo.weather.collectAsState()
		val scope = rememberCoroutineScope()
		var detecting by remember { mutableStateOf(false) }
		val w = weather
		SettingRow(
			word(R.string.settings_location),
			when {
				detecting -> word(R.string.settings_detecting)
				w == null -> word(R.string.settings_not_found_yet)
				else -> w.place + when (w.placeSource) { "wifi" -> " · Wi-Fi"; "ip" -> word(R.string.settings_approximate); "manual" -> word(R.string.settings_set_by_you); else -> "" }
			},
			hint = word(R.string.settings_ok_detects_again_to_pick),
		) {
			if (!detecting) scope.launch {
				detecting = true
				runCatching {
					repo.location.clearManual()
					repo.location.detectNow()
					repo.refreshIfStale(force = true)
				}
				detecting = false
			}
		}
	}

	@Composable
	fun WatchingRows() {
		Choice("quiet_evenings", R.string.evening_quiet, LauncherConfig.QUIET, R.string.evening_quiet_hint, focus = first) { v ->
			v.toIntOrNull()?.let { L10n.tr(R.string.evening_from, clock(it)) } ?: word(R.string.settings_off)
		}
		Switch("next_episode", R.string.settings_next_episode)
		Choice("skip_segments", R.string.settings_skip, LauncherConfig.SKIP_MODES, R.string.settings_skip_hint) {
			word(when (it) { "auto" -> R.string.settings_skip_auto; "off" -> R.string.settings_off; else -> R.string.settings_skip_ask })
		}

		Header(word(R.string.group_language))
		Choice("audio_language", R.string.settings_audio_language, listOf("auto", "original") + Lang.CHOICES, R.string.settings_audio_language_hint) { audio(it) }
		Choice("subtitles", R.string.player_subtitles, LauncherConfig.SUBTITLE_MODES, R.string.settings_subtitles_hint) {
			word(when (it) { "always" -> R.string.settings_always; "off" -> R.string.settings_off; else -> R.string.settings_when_needed })
		}
		if (config.subtitleMode != "off") {
			Choice("subtitle_language", R.string.settings_subtitle_language, listOf("auto") + Lang.CHOICES) { audio(it) }
			Choice("subtitle_size", R.string.settings_subtitle_size, listOf("normal", "large", "huge", "small"), onFocused = sizing) { word(app.thelauncher.player.SIZES.getValue(it)) }
			Switch("online_subtitles", R.string.settings_online_subtitles, R.string.settings_online_subtitles_hint)
			if (config.raw("online_subtitles") != "off") Switch("subtitle_sync", R.string.settings_subtitle_sync, R.string.settings_subtitle_sync_hint)
		}

		Header(word(R.string.group_picture))
		Switch("better_stream", R.string.settings_better_stream, R.string.settings_better_stream_hint)
		Choice("film_cut", R.string.settings_film_cut, listOf("usual", "extended"), R.string.settings_film_cut_hint) { word(if (it == "extended") R.string.cut_extended else R.string.cut_usual) }
		if (android.os.Build.VERSION.SDK_INT >= 31) Choice("frame_rate", R.string.settings_frame_rate, listOf("auto", "force"), R.string.settings_frame_rate_hint) { word(if (it == "force") R.string.settings_always else R.string.settings_frame_rate_auto) }
		Switch("true_black", R.string.settings_true_black, R.string.settings_true_black_hint, default = false)
		Switch("content_warning", R.string.settings_content_warning, R.string.settings_content_warning_hint)
		Switch("seek_preview", R.string.settings_seek_preview, R.string.settings_seek_preview_hint)
	}

	@Composable
	fun ScreensaverRows() {
		val sources = config.screensaverSources
		fun toggle(source: String) = set("screensaver_sources", (if (source in sources) sources - source else sources + source).joinToString(","))
		Choice("screensaver_mix", R.string.settings_show, listOf("photos", "both", "movies"), focus = first) { mix(it) }
		val steps = listOf(30, 60, 120, 300)
		SettingRow(word(R.string.settings_each_image), Durations.seconds(config.screensaverSeconds)) { set("screensaver_seconds", (steps.firstOrNull { it > config.screensaverSeconds } ?: steps.first()).toString()) }
		Choice("screensaver_caption", R.string.settings_place_and_credit, listOf("brief", "always")) { word(if (it == "brief") R.string.settings_a_few_seconds else R.string.settings_always) }
		Header(word(R.string.settings_photos))
		SettingRow(word(R.string.settings_bing_photos), onOff("bing" in sources)) { toggle("bing") }
		SettingRow(word(R.string.settings_wikimedia_picture_of_the_day), onOff("wikimedia" in sources)) { toggle("wikimedia") }
		SettingRow("Unsplash", if (config.unsplashKey == null) word(R.string.settings_needs_a_key_phone_page) else onOff("unsplash" in sources)) { if (config.unsplashKey != null) toggle("unsplash") }
	}

	@Composable
	fun RemoteRows() {
		val context = LocalContext.current
		Choice("settings_button", R.string.settings_settings_button, listOf("panel", "settings"), focus = first) { word(if (it == "panel") R.string.quick_title else R.string.apps_tv_settings) }
		if (config.search && app.thelauncher.search.VoiceInput.available(context)) Switch("voice_search", R.string.settings_voice_search, R.string.settings_voice_search_hint)
		Switch("ps_nudge", R.string.settings_ps_nudge)
		// Quick settings shows which Wi-Fi / Bluetooth device: needs Android permissions, asked here only.
		val names = QuickStatus.namesAllowed(context)
		SettingRow(word(R.string.settings_quick_names), onOff(names), hint = word(R.string.settings_quick_names_hint)) {
			if (!names) (context as? android.app.Activity)?.requestPermissions(QuickStatus.NAME_PERMISSIONS, 21)
			else runCatching {
				context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
			}
		}
		// TizenTube as YouTube: name, logo, banner, and the remote's YouTube button.
		val tizenTube = remember { runCatching { context.packageManager.getPackageInfo(app.thelauncher.icons.IconDatabase.TIZENTUBE, 0) }.isSuccess }
		if (tizenTube) YouTubeRows(context)
	}

	@Composable
	private fun YouTubeRows(context: Context) {
		Header("YouTube")
		val as_ = config.tizenTubeAsYouTube
		SettingRow(word(R.string.settings_show_tizentube_as_youtube), onOff(as_), hint = word(R.string.settings_youtube_s_name_logo_and)) {
			app.thelauncher.icons.IconDatabase.tizenTubeAsYouTube = !as_
			app.thelauncher.keys.KeyRemap.setOn(context, !as_)
			set(LauncherConfig.KEY_YT_CAMOUFLAGE, if (as_) "off" else "on")
		}
		if (!as_) return
		val remap = app.thelauncher.keys.KeyRemap
		val on = remap.isOn(context)
		val learning = remap.isLearning(context)
		// The service writes the learned key; show it as soon as it does.
		DisposableEffect(learning) {
			val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)
			val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed() }
			if (learning) prefs.registerOnSharedPreferenceChangeListener(listener)
			onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
		}
		SettingRow(
			word(R.string.settings_youtube_button),
			when {
				!on -> word(R.string.settings_needs_permission)
				learning -> word(R.string.settings_press_it_now)
				else -> remap.keyName(context) ?: word(R.string.settings_not_learned_yet)
			},
			hint = word(if (!on) R.string.settings_ok_opens_accessibility_switch_on else R.string.settings_ok_then_press_the_youtube),
		) {
			when {
				!on && !remap.setOn(context, true) -> remap.openSystemSettings(context)
				learning -> remap.stopLearning(context)
				else -> remap.startLearning(context)
			}
			changed()
		}
	}

	@Composable
	fun TvRows(onPin: () -> Unit, onFirstEvening: () -> Unit) {
		val context = LocalContext.current
		// Optional PIN for this screen (guest / kids TVs); also hides Hide and Uninstall in All apps.
		val pin = app.thelauncher.lock.PinLock.isSet(context)
		SettingRow(word(R.string.pin_lock), onOff(pin), hint = word(R.string.pin_hint), focus = first) {
			if (pin) { app.thelauncher.lock.PinLock.clear(context); changed() } else onPin()
		}
		if (app.thelauncher.profile.Profiles.list(context).all.size > 1) Switch("ask_on_wake", R.string.who_ask, default = false)
		val reports = app.thelauncher.diag.Reports
		val sending = reports.enabled(context)
		SettingRow(word(R.string.settings_send_anonymous_reports), if (!reports.available) word(R.string.settings_not_set_up_in_this) else onOff(sending), hint = word(R.string.settings_crashes_and_a_daily_summary)) {
			if (reports.available) { reports.setEnabled(context, !sending); changed() }
		}
		val updater = remember { Updater.forgetLook(); Updater(context.applicationContext) }
		val asked by Updater.look.collectAsState()
		val waiting = remember(asked) { updater.readyVersion }
		val look = if (asked == UpdateLook.Idle && waiting != null) UpdateLook.Ready(waiting) else asked
		SettingRow(
			word(R.string.update_check),
			when (look) {
				UpdateLook.Idle -> ""
				UpdateLook.Asking -> word(R.string.update_looking)
				is UpdateLook.Getting -> L10n.tr(R.string.update_getting, look.version)
				is UpdateLook.Ready -> L10n.tr(R.string.update_is_ready, look.version)
				UpdateLook.UpToDate -> word(R.string.update_up_to_date)
				UpdateLook.NoInternet -> word(R.string.update_no_internet)
				UpdateLook.Failed -> word(R.string.update_failed)
			},
			hint = word(when (look) {
				is UpdateLook.Ready -> if (updater.promptNeeded) R.string.update_ready_ask_hint else R.string.update_ready_hint
				UpdateLook.NoInternet, UpdateLook.Failed -> R.string.update_again_hint
				else -> R.string.update_check_hint
			}),
		) { updater.askNow() }
		SettingRow(
			word(R.string.settings_about),
			"setl ${BuildConfig.VERSION_NAME}",
			hint = "today ends here.\n" + // the one line that is never translated
				(waiting?.let { L10n.tr(R.string.settings_update_installs_when_you_open, it) } ?: word(R.string.settings_updates_itself)).removePrefix(" · ") + "\n" +
				"Based on tv-launcher by Niels van Velzen (GPL-3.0).\n" +
				"This product uses the TMDB API but is not endorsed or certified by TMDB.\n" +
				"Streaming availability by JustWatch.",
		) {}
		SettingRow(word(R.string.first_again), "", onClick = onFirstEvening)
	}
}

/** One of the six: sign, name, and how it's set. */
@Composable
private fun GroupRow(name: String, state: String, icon: ImageVector, focus: FocusRequester?, onClick: () -> Unit) {
	SeatRow(focus, onClick) { ink, _ ->
		Row(Modifier.fillMaxWidth().height(LauncherSpacing.RowHeight), verticalAlignment = Alignment.CenterVertically) {
			Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink(1f)))
			Spacer(Modifier.width(14.dp))
			BasicText(name, Modifier.weight(1f), style = LauncherType.HeroMeta.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1, color = { ink(1f) })
			BasicText(state, style = LauncherType.Label, maxLines = 1, color = { ink(0.62f) })
		}
	}
}
