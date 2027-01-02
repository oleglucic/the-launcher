package app.thelauncher.title

import app.thelauncher.designsystem.component.FactsRow
import app.thelauncher.designsystem.component.FactGap
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.unit.DpSize
import app.thelauncher.designsystem.component.SlidingPanel
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import app.thelauncher.designsystem.LauncherShapes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.allapps.AppMenu
import app.thelauncher.allapps.MenuEntry
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.Durations
import app.thelauncher.designsystem.Frost
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.LocalFrost
import app.thelauncher.designsystem.LocalGlassTone
import app.thelauncher.designsystem.component.IconSquareButton
import app.thelauncher.designsystem.component.MediaBadges
import app.thelauncher.stream.Badges
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.hero.HeroBackdrop
import app.thelauncher.hero.HeroItem
import app.thelauncher.hero.HeroTitle
import app.thelauncher.hero.Trailers
import app.thelauncher.home.Repos
import app.thelauncher.home.requestWithRetry
import app.thelauncher.player.Playback
import app.thelauncher.progress.Marks
import app.thelauncher.progress.Ratings
import app.thelauncher.progress.Rewatches
import app.thelauncher.progress.Spoilers
import app.thelauncher.progress.Watchlist
import app.thelauncher.sources.StreamingServices
import app.thelauncher.stream.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The episodes' place among the sections; everything with a higher number stands below them. */
private const val EPISODES = 1

interface TitleActions {
	/** [again]: seen before, and it should count once more. */
	fun play(item: HeroItem, season: Int?, episode: Int?, fromStart: Boolean = false, pick: String? = null, again: Boolean = false)
	fun nuvio(item: HeroItem, season: Int?, episode: Int?)
	fun service(item: HeroItem)
	fun trailer(item: HeroItem, video: String?)
	fun open(item: HeroItem)
	/** Watched or not, by hand. [episodes] null: a film. */
	fun mark(details: TitleDetails, episodes: Set<String>?, watched: Boolean)
}

/**
 * Sections under each other, like Home: the title fills the screen, Down brings up the next
 * section. Only one layer moves, so nothing is measured or composed again while it does.
 */
@Composable
fun TitleScreen(details: TitleDetails, loaded: Boolean, visit: Int, openVersions: Boolean, actions: TitleActions) {
	val context = LocalContext.current
	val item = details.item
	val scope = rememberCoroutineScope()
	val playFocus = remember { FocusRequester() }
	var section by remember { mutableIntStateOf(0) }
	var versions by remember { mutableStateOf(openVersions) }
	/** What Play would start, for the panel with the other versions. */
	var asked by remember { mutableStateOf<Title?>(null) }
	val tops = remember { mutableStateMapOf<Int, Float>() }
	val density = LocalDensity.current
	// Room for the highlighted episode's text. It always has its place in the page; without an
	// episode the rows below are drawn over it, so opening it only moves layers.
	var telling by remember { mutableStateOf(false) }
	var room by remember { mutableIntStateOf(0) }
	val closed = animateFloatAsState(if (telling) 0f else 1f, tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut), label = "episodeText")
	val offset = animateFloatAsState(
		if (section == 0) 0f else (tops[section] ?: 0f) - with(density) { 56.dp.toPx() } - if (section > EPISODES) room else 0,
		tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut), label = "sections",
	)
	val dim = animateFloatAsState(if (section == 0) 0f else 0.72f, tween(LauncherMotion.ScreenSlide), label = "dim")
	LaunchedEffect(Unit) { requestWithRetry(playFocus) }
	// The words, logo and buttons come up together over the picture, once nothing would move any more.
	// Until then Play already works. A slow answer isn't waited for longer than this.
	var waited by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) { kotlinx.coroutines.delay(SETTLE_MS); waited = true }
	var buttonsKnown by remember { mutableStateOf(false) }

	// Frosted buttons, from this title's own picture.
	var frost by remember { mutableStateOf<ImageBitmap?>(null) }
	var tone by remember { mutableStateOf(0f) }
	LaunchedEffect(item.backdropUrl) {
		val url = item.backdropUrl ?: return@LaunchedEffect
		frost = runCatching { Frost.forScreen(context, url) }.getOrNull()
		tone = Frost.tone(url) ?: 0f
	}

	// For Play: made while the page is read, once everything on it stands.
	LaunchedEffect(loaded, item.logoUrl) {
		val url = item.logoUrl ?: return@LaunchedEffect
		if (!loaded) return@LaunchedEffect
		kotlinx.coroutines.delay(SETTLE_MS)
		app.thelauncher.images.WhiteLogos.of(context, url, download = false)
	}

	var settled by remember { mutableStateOf(false) }
	val complete = waited || loaded && buttonsKnown && (frost != null || item.backdropUrl == null)
	LaunchedEffect(complete) { if (complete) settled = true }
	val arrival = animateFloatAsState(if (settled) 1f else 0f, tween(ARRIVE_MS, delayMillis = 80, easing = LauncherMotion.EaseOut), label = "arrival")

	CompositionLocalProvider(LocalFrost provides frost, LocalGlassTone provides tone) {
		Box(Modifier.fillMaxSize().background(LauncherColors.Black)) {
			HeroBackdrop(item, Modifier.fillMaxSize(), page = true)
			Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim.value }.background(LauncherColors.Black))
			Column(
				Modifier
					.fillMaxWidth()
					.wrapContentHeight(Alignment.Top, unbounded = true)
					.graphicsLayer { translationY = -offset.value + (1f - arrival.value) * 8.dp.toPx(); alpha = arrival.value },
			) {
				@Composable fun part(index: Int, content: @Composable () -> Unit) = Box(
					Modifier
						.fillMaxWidth()
						.onPlaced { tops[index] = it.positionInParent().y }
						.onFocusChanged { if (it.hasFocus) section = index },
				) {
					// Inside, so where the section stands is measured without it.
					if (index > EPISODES) Box(Modifier.fillMaxWidth().graphicsLayer { translationY = -room * closed.value }) { content() } else content()
				}

				var films by remember(details) { mutableStateOf<List<HeroItem>>(emptyList()) }
				LaunchedEffect(details) { if (details.collection != null) films = Repos.titles(context).collection(details) }
				// Until it's known: as if there were more, which there nearly always is.
				val more = !loaded || details.episodes.isNotEmpty() || details.cast.isNotEmpty() || details.similar.isNotEmpty() || !item.description.isNullOrBlank()
				part(0) { Hero(details, loaded, visit, { asked = it }, { versions = true }, playFocus, actions, { buttonsKnown = true }, Modifier.height(if (more) 474.dp else 540.dp)) }
				if (item.type != "movie" && details.episodes.isNotEmpty()) part(EPISODES) { Episodes(details, visit, actions, { closed.value }, { telling = it }, { room = it }) }
				var cast by remember(details) { mutableStateOf(details.cast) }
				// A long series has a long list: read only for those who look further down.
				val below = section > 0
				LaunchedEffect(details, below) { if (below) Repos.titles(context).everyone(details).let { if (it.size > cast.size) cast = it } }
				if (cast.isNotEmpty()) part(2) {
					Section(L10n.tr(R.string.title_cast)) { itemsIndexed(cast) { _, p -> PersonCard(p) } }
				}
				if (films.isNotEmpty()) part(4) {
					Section(details.collection?.second.orEmpty()) { itemsIndexed(films, key = { _, i -> i.id }) { _, i -> MenuPoster(i, actions::open, wide = true) } }
				}
				if (details.similar.isNotEmpty()) part(3) {
					Section(L10n.tr(R.string.title_similar)) { itemsIndexed(details.similar, key = { _, i -> i.id }) { _, i -> MenuPoster(i, actions::open) } }
				}
				if (!item.description.isNullOrBlank()) part(5) { About(details) }
				Spacer(Modifier.height(LauncherSpacing.XLarge))
			}
			SlidingPanel(visible = versions && asked != null, width = 400.dp) {
				asked?.let { title ->
					fun close() { versions = false; scope.launch { requestWithRetry(playFocus) } }
					Versions(title, onPick = { versions = false; actions.play(item, title.season, title.episode, pick = it.key) }, onClose = ::close)
				}
			}
		}
	}
}

@Composable
private fun Hero(details: TitleDetails, loaded: Boolean, visit: Int, onTitle: (Title) -> Unit, onVersions: () -> Unit, playFocus: FocusRequester, actions: TitleActions, onButtonsKnown: () -> Unit, modifier: Modifier) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val item = details.item
	val ours = remember(visit) { Playback.ready(context) }
	val nuvio = remember(visit) { Trailers.nuvioInstalled(context) }
	val watched by remember { Repos.history(context).items }.collectAsState()
	val fromSimkl by remember { Repos.simkl(context).items }.collectAsState()
	val library by remember { Repos.library(context).entries }.collectAsState()
	val seen = remember(item.id, watched, library) { Marks.state(item.id, watched, library) }
	val resume = remember(item.id, visit, watched, fromSimkl) { Playback.resumePoint(context, item.id) }
	// Not "S1 E1" for a moment when something has been watched: which one is next comes with the episodes.
	val next = if (!loaded && resume?.season == null && seen.any) null else Playback.episodeToPlay(details, resume, seen::episode)
	val title = Title(item.id, next?.first, next?.second, details.minutes, details.original)
	val preparing by remember { Repos.preparer(context).items }.collectAsState()
	val getting = preparing.firstOrNull { it.id == title.id && !it.ready && !it.failed }
	var menu by remember { mutableStateOf(false) }
	LaunchedEffect(title) { onTitle(title) }

	val noRating = remember(item.id, visit, seen, resume) { Spoilers.hidesRating(context, item.id) }
	val again = remember(visit) { Rewatches.offered(context) } && (if (item.type == "movie") seen.film else next != null && seen.episode("${next.first}:${next.second}"))

	var late by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) { kotlinx.coroutines.delay(SETTLE_MS); late = true }
	var list by remember { mutableStateOf<Watchlist.State?>(null) }
	var mine by remember { mutableStateOf<Int?>(null) }
	var knownFor by remember { mutableStateOf<String?>(null) }
	LaunchedEffect(item.id, visit, library) {
		val listed = Watchlist.state(context, item)
		val stars = Ratings.of(context, item)
		list = listed
		mine = stars
		knownFor = item.id
	}
	// The number a title is known by can change when its details arrive, and the buttons with it.
	LaunchedEffect(loaded, knownFor) { if (loaded && knownFor == item.id) onButtonsKnown() }

	Column(modifier.padding(horizontal = LauncherSpacing.SafeHorizontal).padding(top = LauncherSpacing.SafeVertical)) {
		Spacer(Modifier.weight(1f))
		// Wide logos are held by the width, tall ones by the height: none shouts over the picture.
		Box(Modifier.heightIn(min = 64.dp).widthIn(max = if (item.logoUrl != null) 270.dp else 460.dp), contentAlignment = Alignment.BottomStart) {
			// Not the name for a moment when a logo is on its way.
			if (loaded || item.logoUrl != null || late) HeroTitle(item, 64.dp, fade = true)
		}
		var scores by remember(details) { mutableStateOf<List<String>>(emptyList()) }
		LaunchedEffect(details) { scores = Repos.titles(context).scores(details) }
		Spacer(Modifier.height(14.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(FactGap)) {
			FactsRow(
				listOfNotNull(
					item.year,
					item.genres.take(2).takeIf { it.isNotEmpty() }?.joinToString(", ")?.lowercase(L10n.dateLocale),
					item.runtime,
					details.certificate,
				),
				rating = item.rating.takeIf { !noRating },
				modifier = Modifier.alignByBaseline(),
			)
			// At the end of the line, so nothing moves when they arrive.
			AnimatedVisibility(scores.isNotEmpty() && !noRating, Modifier.alignByBaseline(), enter = fadeIn(tween(ARRIVE_MS)), exit = ExitTransition.None) { FactsRow(scores, null) }
		}
		Spacer(Modifier.height(10.dp))
		// Two lines to decide by; the longest text is under About.
		BasicText((details.brief ?: item.description).orEmpty(), Modifier.width(460.dp), style = LauncherType.Body, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
		if (ours) WhatPlays(title, loaded)
		Spacer(Modifier.height(16.dp))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Medium)) {
			val service = item.watchOn?.let(StreamingServices::nameOf)
			Box {
				PillButton(
					text = when {
						getting != null -> L10n.tr(R.string.title_getting_ready, (getting.progress * 100).toInt())
						ours -> playLabel(next, resume?.started == true)
						nuvio -> L10n.tr(R.string.hero_play_in_nuvio)
						service != null -> L10n.tr(R.string.hero_watch_on, service)
						else -> L10n.tr(R.string.hero_trailer)
					},
					onClick = {
						when {
							ours -> actions.play(item, next?.first, next?.second)
							nuvio -> actions.nuvio(item, next?.first, next?.second)
							service != null -> actions.service(item)
							else -> actions.trailer(item, details.trailer)
						}
					},
					// Held: choices most people never need.
					onLongClick = if (ours) ({ menu = true }) else null,
					icon = LauncherIcons.Play,
					modifier = Modifier.focusRequester(playFocus),
				)
				if (menu) {
					val close = { menu = false }
					AppMenu(
						title = null,
						entries = buildList {
							add(MenuEntry(L10n.tr(R.string.title_start_over)) { close(); actions.play(item, next?.first, next?.second, fromStart = true) })
							if (again) add(MenuEntry(L10n.tr(R.string.title_watch_again)) { close(); actions.play(item, next?.first, next?.second, fromStart = true, again = true) })
							add(MenuEntry(L10n.tr(R.string.title_versions)) { close(); onVersions() })
							if (nuvio) add(MenuEntry(L10n.tr(R.string.title_open_in_nuvio)) { close(); actions.nuvio(item, next?.first, next?.second) })
						},
						onDismiss = close,
					)
				}
			}
			if ((ours || nuvio || service != null) && details.trailer != null) IconSquareButton(
				icon = LauncherIcons.Trailer,
				contentDescription = L10n.tr(R.string.hero_trailer),
				named = true,
				onClick = { actions.trailer(item, details.trailer) },
			)
			list?.takeIf { it.available }?.let { state ->
				IconSquareButton(
					icon = LauncherIcons.MyList,
					filled = LauncherIcons.MyListFilled,
					on = state.listed,
					contentDescription = L10n.tr(if (state.listed) R.string.my_list_on else R.string.my_list_add),
					named = true,
					onClick = { scope.launch { Watchlist.toggle(context, item, state) } },
				)
			}
			val order = remember(details) { details.order }
			if (item.id.startsWith("tt") && (item.type == "movie" || order.isNotEmpty())) Box {
				val all = if (item.type == "movie") seen.film else order.all(seen::episode)
				var choose by remember { mutableStateOf(false) }
				IconSquareButton(
					icon = LauncherIcons.Watched,
					filled = LauncherIcons.WatchedFilled,
					on = all,
					contentDescription = L10n.tr(if (all) R.string.title_mark_unwatched else R.string.title_mark_watched),
					named = true,
					// A whole series is asked about first: one press must not change every episode.
					onClick = { if (item.type == "movie") actions.mark(details, null, !all) else choose = true },
				)
				if (choose) MarkMenu(L10n.tr(R.string.title_mark_all), order.toSet(), seen, { set, done -> actions.mark(details, set, done) }) { choose = false }
			}
			var rating by remember { mutableStateOf(false) }
			mine?.let { stars ->
				val star = remember { FocusRequester() }
				IconSquareButton(
					icon = LauncherIcons.Star,
					filled = LauncherIcons.StarFilled,
					on = stars > 0,
					contentDescription = L10n.tr(R.string.title_rate),
					named = !rating,
					onClick = { rating = true },
					modifier = Modifier.focusRequester(star),
				)
				if (rating) RatingRow(stars, save = { new -> Ratings.rate(context, item, new).also { if (it) mine = new } }, onClose = { back ->
					if (back) runCatching { star.requestFocus() }
					rating = false
				})
			}
			if (resume?.started == true && getting == null && ours && !rating) Column(Modifier.width(120.dp)) {
				val minutes = details.episode(next?.first, next?.second)?.minutes ?: details.minutes
				if (minutes != null) BasicText(Playback.timeLeft((minutes * 60_000L * (1f - resume.fraction)).toLong()), Modifier.padding(bottom = 6.dp), style = LauncherType.Time, maxLines = 1, color = { LauncherColors.TextTertiary })
				app.thelauncher.designsystem.component.ProgressBar(resume.fraction)
			}
		}
		Spacer(Modifier.height(20.dp))
	}
}

/** What Play would start: picture and sound. Takes no room until it's known, then glides in. */
@Composable
private fun WhatPlays(title: Title, loaded: Boolean) {
	val context = LocalContext.current
	var badges by remember(title.id) { mutableStateOf<List<String>>(emptyList()) }
	LaunchedEffect(title.id, loaded) {
		// Not before the running time and language are known: the best version is chosen by them.
		if (!loaded || !title.id.startsWith("tt")) return@LaunchedEffect
		kotlinx.coroutines.delay(400) // passing through
		// Always what Play would start at this moment: a slow source may still have something better.
		try {
			Repos.streamFinder(context).updates(title).collect { found -> 
				found.ready.firstOrNull()?.let {
					badges = Badges.of(it.release, found.tv)
					// Home says the same the next time the title stands there.
					app.thelauncher.hero.HomeBadges.keep(context, title.imdb, badges)
				}
			 }
		} catch (e: CancellationException) { throw e } catch (e: Exception) { }
	}
	AnimatedVisibility(
		badges.isNotEmpty(),
		enter = expandVertically(tween(BADGES_IN, easing = LauncherMotion.EaseInOut), expandFrom = Alignment.Top) + fadeIn(tween(BADGES_IN, delayMillis = BADGES_IN / 3)),
		exit = ExitTransition.None,
	) { MediaBadges(badges, Modifier.padding(top = 10.dp).height(18.dp)) }
}

private const val BADGES_IN = 360
private const val ARRIVE_MS = 380
private const val SEEN_MS = 250L
private const val SETTLE_MS = 1_500L

private fun playLabel(episode: Pair<Int, Int>?, started: Boolean): String {
	val verb = L10n.tr(if (started) R.string.title_resume else R.string.title_play)
	return if (episode == null) verb else "$verb S${episode.first} E${episode.second}"
}

/** "Watched" and "Not watched" for [episodes]: only what would change something. */
@Composable
private fun MarkMenu(title: String?, episodes: Set<String>, seen: Marks.State, onMark: (Set<String>, Boolean) -> Unit, onClose: () -> Unit) = AppMenu(
	title = title,
	entries = buildList {
		if (episodes.any { !seen.episode(it) }) add(MenuEntry(L10n.tr(R.string.title_mark_watched)) { onClose(); onMark(episodes, true) })
		if (episodes.any(seen::episode)) add(MenuEntry(L10n.tr(R.string.title_mark_unwatched)) { onClose(); onMark(episodes, false) })
	},
	onDismiss = onClose,
	width = 230.dp,
)

/** The whole story beside everything there's no room for at the top. */
@Composable
private fun About(details: TitleDetails) {
	val item = details.item
	val context = LocalContext.current
	val facts = remember(details) { if (Spoilers.hidesRating(context, item.id)) details.facts.filter { it.first != R.string.fact_rating } else details.facts }
	val source = remember { MutableInteractionSource() }
	Column(Modifier.padding(horizontal = LauncherSpacing.SafeHorizontal).padding(bottom = 10.dp)) {
		BasicText(L10n.tr(R.string.title_about), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
		Spacer(Modifier.height(14.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
			Box(Modifier.weight(1f).tvClickable(source) {}.launcherFocus(source, cornerRadius = LauncherRadius.Panel, scale = 1.02f, lit = false).background(LauncherColors.OnPanel, LauncherShapes.Panel)) {
				Column(Modifier.fillMaxWidth().padding(20.dp)) {
					BasicText(details.tagline ?: item.title, style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
					Spacer(Modifier.height(10.dp))
					BasicText((details.story ?: item.description).orEmpty(), style = LauncherType.Body, color = { LauncherColors.TextSecondary })
				}
			}
			if (facts.isNotEmpty()) Row(Modifier.weight(1f).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
				// Read down, then across: the most interesting first.
				facts.chunked((facts.size + 1) / 2).forEach { column ->
					Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
						column.forEach { (name, value) ->
							Column {
								BasicText(L10n.tr(name), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
								BasicText(value, Modifier.padding(top = 2.dp), style = LauncherType.CardTitle, color = { LauncherColors.TextPrimary })
							}
						}
					}
				}
			}
		}
	}
}

/** A full-bleed row with its heading; focused cards at either end are never clipped. */
@Composable
private fun Section(heading: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
	Column(Modifier.padding(bottom = 10.dp)) {
		BasicText(heading, Modifier.padding(horizontal = LauncherSpacing.SafeHorizontal), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
		LazyRow(
			Modifier.focusRestorer().focusGroup(),
			contentPadding = PaddingValues(horizontal = LauncherSpacing.SafeHorizontal, vertical = 12.dp),
			horizontalArrangement = Arrangement.spacedBy(14.dp),
			content = content,
		)
	}
}

@Composable
private fun Episodes(details: TitleDetails, visit: Int, actions: TitleActions, closed: () -> Float, onTelling: (Boolean) -> Unit, onRoom: (Int) -> Unit) {
	val context = LocalContext.current
	val item = details.item
	val watched by remember { Repos.history(context).items }.collectAsState()
	val library by remember { Repos.library(context).entries }.collectAsState()
	val seen = remember(item.id, watched, library) { Marks.state(item.id, watched, library) }
	val order = remember(details) { details.order }
	val canMark = item.id.startsWith("tt")
	val fromSimkl by remember { Repos.simkl(context).items }.collectAsState()
	val resume = remember(item.id, visit, watched, fromSimkl) { Playback.resumePoint(context, item.id) }
	val next = Playback.episodeToPlay(details, resume, seen::episode)
	val seasons = details.seasons
	var season by remember(seasons) { mutableIntStateOf(next?.first?.takeIf { it in seasons } ?: seasons.first()) }
	/** Someone is choosing here: nothing may move by itself. Not a state, nothing is drawn from it. */
	val inside = remember { booleanArrayOf(false) }
	/** The episode with the seat; nothing is drawn from it either. */
	val on = remember { arrayOfNulls<String>(1) }
	val scope = rememberCoroutineScope()
	val keys = LocalFocusManager.current
	// The history and Simkl's lists may arrive after the page.
	LaunchedEffect(next) { if (!inside[0]) next?.first?.takeIf { it in seasons }?.let { season = it } }
	// Where scrolling puts what has the focus on a TV, so the row doesn't move when it's entered.
	val pivot = with(LocalDensity.current) { -(LocalConfiguration.current.screenWidthDp.dp * 0.3f - LauncherSpacing.SafeHorizontal).roundToPx() }
	// Cinemeta's list at once; TMDB's texts and pictures when they arrive.
	var episodes by remember(details, season) { mutableStateOf(details.episodes.filter { it.season == season }.sortedBy { it.number }) }
	LaunchedEffect(details, season) { episodes = Repos.titles(context).season(details, season) }
	val spoilers = remember(visit) { Spoilers.of(context) }
	val rewatches = remember(visit) { Rewatches.offered(context) && Playback.ready(context) }
	val dates = remember { DateTimeFormatter.ofPattern(if (L10n.serbian) "d. MMMM yyyy." else "d MMMM yyyy", L10n.dateLocale) }
	var described by remember(season) { mutableStateOf<Episode?>(null) }
	Column(Modifier.padding(bottom = 6.dp).onFocusChanged { inside[0] = it.hasFocus }) {
		if (seasons.size > 1) {
			val chips = rememberLazyListState()
			val chosen = remember { FocusRequester() }
			LaunchedEffect(season) { if (!inside[0]) chips.scrollToItem(seasons.indexOf(season).coerceAtLeast(0), pivot) }
			LazyRow(
				// Resting on a season opens it: coming from above must land on the one that's open.
				Modifier.focusRestorer(chosen).focusGroup(),
				state = chips,
				contentPadding = PaddingValues(horizontal = LauncherSpacing.SafeHorizontal, vertical = 6.dp),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				itemsIndexed(seasons, key = { _, s -> s }) { _, s ->
					Box(if (s == season) Modifier.focusRequester(chosen) else Modifier) {
						var menu by remember { mutableStateOf(false) }
						val name = if (s == 0) L10n.tr(R.string.title_specials) else L10n.tr(R.string.title_season, s)
						val all = remember(details, s) { details.episodes.filter { it.season == s && (it.aired || it.airedAt == null) }.map { "$s:${it.number}" }.toSet() }
						Chip(name, selected = s == season, onLongClick = if (canMark && all.isNotEmpty()) ({ menu = true }) else null) { season = s }
						if (menu) MarkMenu(name, all, seen, { set, done -> actions.mark(details, set, done) }) { menu = false }
					}
				}
			}
		} else {
			BasicText(L10n.tr(R.string.title_episodes), Modifier.padding(horizontal = LauncherSpacing.SafeHorizontal), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
		}
		val state = rememberLazyListState()
		val current = episodes.indexOfFirst { next?.first == it.season && next?.second == it.number }
		val currentFocus = remember { FocusRequester() }
		LaunchedEffect(season) { state.scrollToItem(current.coerceAtLeast(0), pivot) }
		LaunchedEffect(current) { if (!inside[0]) state.scrollToItem(current.coerceAtLeast(0), pivot) }
		LazyRow(
			Modifier.onFocusChanged { onTelling(it.hasFocus) }.focusRestorer(if (current >= 0) currentFocus else FocusRequester.Default).focusGroup(),
			state = state,
			contentPadding = PaddingValues(horizontal = LauncherSpacing.SafeHorizontal, vertical = 12.dp),
			horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			itemsIndexed(episodes, key = { _, e -> "${e.season}:${e.number}" }) { index, e ->
				val key = "${e.season}:${e.number}"
				val done = seen.episode(key)
				var menu by remember { mutableStateOf(false) }
				val here = resume?.season == e.season && resume?.episode == e.number
				val known = e.aired || e.airedAt == null
				EpisodeCard(
					episode = e,
					caption = when {
						!known -> e.airedAt?.let { L10n.tr(R.string.title_airs, dates.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))) }
						done -> L10n.tr(R.string.title_watched)
						else -> (e.minutes ?: details.minutes)?.let(Durations::minutes)
					},
					progress = if (here && resume?.started == true) resume?.fraction else null,
					hidden = spoilers.pictures && !done,
					nameless = spoilers.titles && !done,
					watched = done,
					onLongClick = { if (canMark && known) menu = true },
					menuOpen = menu,
					menu = {
						if (menu) {
							val close = { menu = false }
							// Everything up to here, for a series begun somewhere else.
							val before = order.take(order.indexOf(key) + 1).toSet()
							AppMenu(
								title = "S${e.season} E${e.number}",
								entries = buildList {
									add(MenuEntry(L10n.tr(if (done) R.string.title_mark_unwatched else R.string.title_mark_watched)) {
										close()
										actions.mark(details, setOf(key), !done)
										// Seen: on to the next one, unless the seat has already moved.
										if (!done) scope.launch { delay(SEEN_MS); if (on[0] == key) keys.moveFocus(FocusDirection.Right) }
									})
									if (done && rewatches) add(MenuEntry(L10n.tr(R.string.title_watch_again)) { close(); actions.play(item, e.season, e.number, fromStart = true, again = true) })
									if (before.count { !seen.episode(it) } > 1) add(MenuEntry(L10n.tr(R.string.title_mark_up_to)) { close(); actions.mark(details, before, true) })
								},
								onDismiss = close,
								width = 230.dp,
								joined = DpSize(178.dp, 100.dp),
							)
						}
					},
					onClick = {
						if (known) {
							if (Playback.ready(context)) actions.play(item, e.season, e.number) else if (Trailers.nuvioInstalled(context)) actions.nuvio(item, e.season, e.number)
						}
					},
					modifier = Modifier
						.then(if (index == current) Modifier.focusRequester(currentFocus) else Modifier)
						.onFocusChanged { if (it.hasFocus) on[0] = key; if (it.hasFocus) described = e.takeIf { !spoilers.texts || done } },
				)
			}
		}
		// Both the text and its translation: empty for a moment rather than in the wrong language first.
		var told by remember { mutableStateOf("") }
		LaunchedEffect(described) { told = ""; told = described?.let { Repos.titles(context).told(it) }.orEmpty() }
		Box(Modifier.onSizeChanged { onRoom(it.height) }.graphicsLayer { alpha = 1f - closed() }) { Overview { told } }
	}
}

/** On its own: read here, a new text doesn't draw the whole row of episodes again. */
@Composable
private fun Overview(text: () -> String) =
	BasicText(text(), Modifier.padding(horizontal = LauncherSpacing.SafeHorizontal).width(640.dp), style = LauncherType.Body, minLines = 3, maxLines = 3, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })

@Composable
internal fun Chip(text: String, selected: Boolean, onLongClick: (() -> Unit)? = null, onSelect: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	val focused by source.collectIsFocusedAsState()
	// Moving along the seasons shows them; a short rest first, so passing by loads nothing.
	LaunchedEffect(focused) {
		if (!focused || selected) return@LaunchedEffect
		kotlinx.coroutines.delay(250)
		onSelect()
	}
	BasicText(
		text,
		Modifier
			.drawBehind {
				val rest = LauncherColors.White.copy(alpha = if (selected) 0.18f else 0f)
				drawRoundRect(lerp(rest, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
			}
			.tvClickable(source, onLongClick = onLongClick, onClick = onSelect)
			.padding(horizontal = 14.dp, vertical = 7.dp),
		style = LauncherType.Button,
		maxLines = 1,
		color = { lerp(if (selected) LauncherColors.TextPrimary else LauncherColors.TextSecondary, LauncherColors.OnFocus, progress) },
	)
}

