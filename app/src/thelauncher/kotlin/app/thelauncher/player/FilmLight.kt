package app.thelauncher.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.home.animationsOff
import app.thelauncher.images.WhiteLogo
import app.thelauncher.images.WhiteLogos
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import nl.ndat.tvlauncher.R

/** Looks up the film's white logo. On a slow line nothing is fetched for it. */
@Composable
internal fun FindLogo(ui: PlayerUi) {
	val context = LocalContext.current
	val item = ui.details?.item
	LaunchedEffect(item?.id, item?.logoUrl) {
		if (item == null) return@LaunchedEffect
		if (ui.logoOf != item.id) { ui.logoOf = item.id; ui.logo = null; ui.noLogo = false }
		if (ui.logo != null) return@LaunchedEffect
		// Its details may still bring one; the name doesn't stand there for a moment before that.
		val url = item.logoUrl ?: run { delay(2_500); ui.noLogo = true; return@LaunchedEffect }
		val quick = (Repos.streamFinder(context).line ?: QUICK) >= QUICK
		ui.logo = WhiteLogos.of(context, url, download = quick)
		ui.noLogo = ui.logo == null
	}
}

/** From here on (Mbit/s) a logo of some kilobytes takes nothing away from the film. */
private const val QUICK = 5.0

/**
 * The film's own logo in white, and the light that rises through it: dim below, and over it the same one,
 * cut off at [light] (0 to 1) from the bottom. Without a logo the title in our letters.
 */
@Composable
private fun Logo(ui: PlayerUi, light: () -> Float, dim: () -> Float, part: Float) {
	val there = animateFloatAsState(if (ui.logo != null || ui.noLogo) 1f else 0f, tween(500, easing = LauncherMotion.EaseOut), label = "logo")
	val loading = L10n.tr(R.string.player_loading)
	Box(Modifier.graphicsLayer { alpha = there.value }.clearAndSetSemantics { contentDescription = ui.heading + ", " + loading }) {
		val logo = ui.logo
		if (logo != null) {
			Picture(logo, part, Modifier.graphicsLayer { alpha = dim() })
			Picture(logo, part, Modifier.risen(light, { 0f }, { 1f }))
		} else if (ui.noLogo) {
			// Where the letters really begin and end, as shares of the height.
			var top by remember { mutableFloatStateOf(0f) }
			var bottom by remember { mutableFloatStateOf(1f) }
			val style = TitleStyle.copy(fontSize = TitleStyle.fontSize * part)
			@Composable fun title(modifier: Modifier) = BasicText(
				ui.heading.lowercase(L10n.dateLocale), modifier.widthIn(max = 750.dp), style = style, maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.White },
				onTextLayout = {
					val em = it.layoutInput.style.fontSize.value * it.layoutInput.density.density * it.layoutInput.density.fontScale
					top = ((it.firstBaseline - 0.76f * em) / it.size.height).coerceIn(0f, 1f)
					bottom = ((it.lastBaseline + 0.22f * em) / it.size.height).coerceIn(0f, 1f)
				},
			)
			title(Modifier.graphicsLayer { alpha = dim() })
			title(Modifier.risen(light, { top }, { bottom }))
		}
	}
}

@Composable
private fun Picture(logo: WhiteLogo, part: Float, modifier: Modifier) =
	Image(logo.image, null, modifier.size((logo.width * part).dp, (logo.height * part).dp), contentScale = ContentScale.FillBounds, colorFilter = White)

private val White = ColorFilter.tint(Color.White)
private val TitleStyle = LauncherType.HeroTitle.copy(fontSize = 54.sp, lineHeight = 1.2.em, textAlign = TextAlign.Center)

private fun Modifier.risen(light: () -> Float, top: () -> Float, bottom: () -> Float) = drawWithContent {
	val l = light()
	if (l > 0f) clipRect(top = size.height * (bottom() - (bottom() - top()) * l)) { this@drawWithContent.drawContent() }
}

/** The light before a film. */
internal object Sunrise {
	/** From the bottom to the top. */
	const val WHOLE_MS = 2_000
	/** The loader goes quite dark first: straight into the film one sees the film's edges through it. */
	const val DARK_MS = 500
	/** And the film comes out of the black. It plays from the start of it. */
	const val FADE_MS = 900
	/** Full: it stays a moment before the film comes. */
	const val FULL_MS = 150L
	/** Whatever happens, the film doesn't wait longer than this. */
	const val LONGEST_MS = 3_500L

	/** The rest of the way at the same pace, but never a jump. */
	fun left(light: Float, whole: Int): Int = (whole * (1f - light.coerceIn(0f, 1f))).toInt().coerceAtLeast(minOf(300, whole))
}

/**
 * Rises to what is really loaded and never goes back, also not when another version takes over.
 * [finish]: the film is ready and waits for the light to get to the top, and for [then].
 */
@Composable
private fun rising(to: Float, from: Any?, ui: PlayerUi? = null, finish: PlayerSession? = null, then: suspend () -> Unit = {}): Animatable<Float, *> {
	val light = remember(from) { Animatable(0f) }
	LaunchedEffect(light, if (finish != null) 1f else to, finish) {
		if (finish != null) {
			// Nothing to light up yet: the film isn't held up for an empty screen.
			if (ui != null && withTimeoutOrNull(500) { snapshotFlow { ui.logo != null || ui.noLogo }.first { it } } != null) {
				light.animateTo(1f, tween(finish.riseLeft(light.value), easing = LauncherMotion.EaseOut))
				delay(Sunrise.FULL_MS)
				then()
			}
			finish.letGo()
		} else if (to > light.value) light.animateTo(to, tween(900, easing = LauncherMotion.EaseOut))
	}
	return light
}

/** Before the film: breathes while setl looks for it, then the light rises, and at the top the loader [goDark]. [calm]: a message stands below it. */
@Composable
internal fun BoxScope.BeforeFilm(session: PlayerSession?, ui: PlayerUi, calm: Boolean, goDark: suspend () -> Unit) {
	var high by remember { mutableFloatStateOf(0f) }
	val looking = session == null || session.linking
	val loaded = session?.loaded ?: 0f
	val offline = ui.offline || session?.offline == true
	LaunchedEffect(looking, loaded, calm, offline) { if (calm) high = 1f else if (!looking && !offline && loaded > high) high = loaded }
	val light = rising(high, null, ui, session?.takeIf { it.finishing && !calm }, goDark)
	// Without internet nothing rises and nothing breathes.
	val begun = calm || !looking || offline || high > 0f
	val dim = breath(begun)
	Box(Modifier.align(Alignment.TopCenter).height(325.dp), contentAlignment = Alignment.BottomCenter) { Logo(ui, { light.value }, { dim.value }, 1f) }

	var late by remember { mutableStateOf(false) }
	var minute by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) { delay(10_000); late = true; delay(50_000); minute = true }
	val text = when {
		calm -> null
		offline -> L10n.tr(if (ui.series) R.string.offline_episode else R.string.offline_film)
		!late || session?.slowLine != true -> null
		minute -> L10n.tr(R.string.slow_before_long)
		else -> L10n.tr(if (ui.series) R.string.slow_before_episode else R.string.slow_before_film)
	}
	LaunchedEffect(text != null) { if (text != null) Diagnostics.count(if (offline) "player_before_says:offline" else "player_before_says:slow") }
	Sentence(text, 373f)
}

/** In for four seconds, out for six: the pace of someone at rest. Still at 30 % once [begun]. */
@Composable
private fun breath(begun: Boolean): State<Float> {
	val still = animationsOff(LocalContext.current)
	val dim = remember { Animatable(if (still) DIM else 0.26f) }
	LaunchedEffect(begun, still) {
		if (begun || still) dim.animateTo(DIM, tween(500, easing = LauncherMotion.EaseOut))
		else while (true) {
			dim.animateTo(0.46f, tween(4_000, easing = LauncherMotion.EaseInOut))
			dim.animateTo(0.26f, tween(6_000, easing = LauncherMotion.EaseInOut))
		}
	}
	return dim.asState()
}

private const val DIM = 0.3f

/** The film has stopped by itself: the room gets darker, and the light rises until it goes on. */
@Composable
internal fun BoxScope.FilmStops(session: PlayerSession, ui: PlayerUi, keepPlace: () -> Unit) {
	val waits = session.opened && !session.failed && !session.ended && !session.paused && ui.seekTarget == null && (session.buffering || session.reconnecting)
	var on by remember(session) { mutableStateOf(false) }
	var words by remember(session) { mutableStateOf(false) }
	var minute by remember(session) { mutableStateOf(false) }
	/** Once known, it stays the reason for this stop. */
	var slow by remember(session) { mutableStateOf(false) }
	var stop by remember(session) { mutableLongStateOf(0L) }
	var high by remember(session) { mutableFloatStateOf(0f) }
	var said by remember(session) { mutableStateOf(false) }
	val light = rising(high, stop)
	LaunchedEffect(session, waits) {
		if (waits) {
			if (!on) { stop++; high = 0f; slow = false }
			val jumped = session.sinceSeek < 1_500
			delay(if (jumped) 500 else 2_000)
			if (!on) Diagnostics.count(if (jumped) "player_waits:jump" else "player_waits:stop")
			on = true
			ui.waits = true
			keepPlace()
			// The reason is said once in a film; later only when it takes long.
			delay((if (ui.reasonSaid) 10_000L else 2_000L) - if (jumped) 500 else 2_000)
			words = true
			delay(50_000)
			keepPlace()
			minute = true
		} else {
			// Full: it stays a moment. The film is already going on.
			if (on && session.loaded >= 1f && light.value > 0.9f) delay(300)
			if (said) { ui.reasonSaid = true; said = false }
			on = false
			ui.waits = false
			words = false
			minute = false
		}
	}
	LaunchedEffect(session.loaded, session.offline, on, waits) { if ((waits || on) && !session.offline) high = maxOf(high, session.loaded) }
	if (waits && session.slowLine && !slow) slow = true
	AnimatedVisibility(on, enter = fadeIn(tween(500, easing = LauncherMotion.EaseOut)), exit = fadeOut(tween(330, easing = LauncherMotion.EaseOut))) {
		Box(Modifier.fillMaxSize().background(LauncherColors.Black.copy(alpha = 0.6f))) {
			Box(Modifier.align(Alignment.TopCenter).height(253.dp), contentAlignment = Alignment.BottomCenter) { Logo(ui, { light.value }, { DIM }, 0.75f) }
		}
	}
	val text = when {
		!on || !words && !session.offline -> null
		session.offline && minute -> L10n.tr(R.string.offline_long, clock(session.position))
		session.offline -> L10n.tr(if (ui.series) R.string.offline_episode else R.string.offline_film)
		slow && minute -> L10n.tr(R.string.slow_long, clock(session.position))
		slow -> L10n.tr(if (ui.series) R.string.slow_episode else R.string.slow_film)
		else -> L10n.tr(if (ui.series) R.string.still_loading_episode else R.string.still_loading_film)
	}
	LaunchedEffect(text) {
		if (text == null) return@LaunchedEffect
		said = true
		Diagnostics.count("player_says:" + (if (session.offline) "offline" else if (slow) "slow" else "unknown") + if (minute) "_long" else "")
	}
	Sentence(text, 275f)
}

/** One short line, [top] dp from above. It only fades, and once it's there it stays for at least a second. */
@Composable
private fun BoxScope.Sentence(text: String?, top: Float) {
	var shown by remember { mutableStateOf<String?>(null) }
	var since by remember { mutableLongStateOf(0L) }
	val there = remember { Animatable(0f) }
	LaunchedEffect(text) {
		if (shown != null && shown != text) {
			delay(1_000 - (android.os.SystemClock.elapsedRealtime() - since))
			there.animateTo(0f, tween(330, easing = LauncherMotion.EaseOut))
			shown = null
		}
		if (text == null) return@LaunchedEffect
		if (shown == null) since = android.os.SystemClock.elapsedRealtime()
		shown = text
		there.animateTo(1f, tween(500, easing = LauncherMotion.EaseOut))
	}
	shown?.let {
		BasicText(
			it,
			// Two shadows: a narrow one for the edge, a wide one for the picture behind.
			Modifier.align(Alignment.TopCenter).padding(top = top.dp).graphicsLayer { alpha = there.value }.semantics { liveRegion = LiveRegionMode.Polite },
			style = SentenceStyle.copy(shadow = Shadow(Color.Black.copy(alpha = 0.67f), Offset.Zero, 24f)), maxLines = 1, color = { LauncherColors.White },
		)
		BasicText(
			it,
			Modifier.align(Alignment.TopCenter).padding(top = top.dp).graphicsLayer { alpha = there.value }.clearAndSetSemantics { },
			style = SentenceStyle.copy(shadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset.Zero, 4f)), maxLines = 1, color = { LauncherColors.White },
		)
	}
}

private val SentenceStyle: TextStyle = LauncherType.SectionTitle.copy(fontSize = 22.sp, lineHeight = 1.1.em, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.025).em, textAlign = TextAlign.Center)

/** The dark behind a note at the top: a shadow alone is too little on a bright picture. */
@Composable
internal fun TopShade() = Box(
	Modifier.fillMaxWidth().height(142.dp).drawBehind {
		drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.8f), 68f / 142f to Color.Black.copy(alpha = 0.6f), 1f to Color.Transparent))
	},
)

/** Once in a film: why the picture isn't as good any more. Never together with the controls or the age note. */
@Composable
internal fun SimplerPicture(session: PlayerSession, ui: PlayerUi) {
	if (ui.simplerSaid || session.lighter == 0) return
	var on by remember { mutableStateOf(false) }
	LaunchedEffect(session) {
		fun free() = session.playing && !ui.visible && !ui.ageNote && !ui.waits && ui.menu == null
		while (true) {
			snapshotFlow { free() }.first { it }
			// A second after the film goes on, and undisturbed until then.
			if (withTimeoutOrNull(1_000) { snapshotFlow { free() }.first { !it } } == null) break
		}
		Diagnostics.count("player_says:simpler")
		on = true
		withTimeoutOrNull(4_500) { snapshotFlow { ui.visible }.first { it } }
		on = false
		delay(400)
		ui.simplerSaid = true
	}
	AnimatedVisibility(on, enter = fadeIn(tween(500, easing = LauncherMotion.EaseOut)), exit = fadeOut(tween(330, easing = LauncherMotion.EaseOut))) {
		TopShade()
		Row(Modifier.padding(start = LauncherSpacing.SafeHorizontal, top = LauncherSpacing.SafeVertical).height(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
			Box(Modifier.size(3.dp, 24.dp).background(LauncherColors.White))
			BasicText(L10n.tr(R.string.slow_simpler), Modifier.padding(start = 10.dp), style = LauncherType.SectionTitle.copy(fontSize = 16.sp, letterSpacing = (-0.015).em), maxLines = 1, color = { LauncherColors.White })
		}
	}
}
