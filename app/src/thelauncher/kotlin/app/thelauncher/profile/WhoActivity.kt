package app.thelauncher.profile

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.HomeActivity
import app.thelauncher.home.requestWithRetry
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Who is watching: the names, and behind them the film each one stopped. Opened from quick settings, by the
 * remote's account button, and when the TV wakes if that is turned on; then it stays until someone is chosen.
 *
 * Diagnostics: who_open:<from>, who_same, profile_change, profile_change_ms, who_picture(_fail).
 */
class WhoActivity : ComponentActivity() {
	private var next by mutableStateOf<Profile?>(null)
	/** The picture of the person who is on the TV may only now be made. */
	private var kept: Job? = null

	override fun onCreate(savedInstanceState: Bundle?) {
		L10n.init(this)
		super.onCreate(savedInstanceState)
		Diagnostics.init(applicationContext)
		Screens.watch(application)
		if (savedInstanceState == null) Diagnostics.count("who_open:" + (intent.getStringExtra(EXTRA_FROM) ?: "?"))
		onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
			// Nobody is chosen for them.
			override fun handleOnBackPressed() { if (!Turn.asking && next == null) finish() }
		})
		val list = Profiles.list(this)
		val people = (list.all + Profile(ProfileList.GUEST)).map { it.copy(name = Profiles.label(it.id, it.name)) }
		kept = lifecycleScope.launch { runCatching { Stopped.keep(applicationContext) } }
		setContent {
			LauncherTheme {
				Names(
					people = people,
					now = people.indexOfFirst { it.id == list.now }.coerceAtLeast(0),
					next = next,
					picture = { id -> if (id == list.now) kept?.join(); Stopped.read(applicationContext, id) },
					onChoose = ::choose,
					onNamed = { named?.complete(Unit) },
				)
			}
		}
	}

	private var named: kotlinx.coroutines.CompletableDeferred<Unit>? = null

	private fun choose(person: Profile) {
		if (next != null) return
		if (person.id == Profiles.now(this)) {
			Diagnostics.count("who_same")
			Profiles.answered(this)
			return finish()
		}
		val shown = kotlinx.coroutines.CompletableDeferred<Unit>().also { named = it }
		next = person
		lifecycleScope.launch {
			if (Profiles.use(applicationContext, person.id) { shown.await() }) Turn.asking = false else next = null
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
	}

	override fun onStop() {
		super.onStop()
		// Left for something else: next time it starts anew. While the TV asks, or changes, it stays.
		if (!Turn.asking && next == null && !isChangingConfigurations) finish()
	}

	companion object {
		private const val EXTRA_FROM = "from"

		fun intent(context: Context, from: String): Intent = Intent(context, WhoActivity::class.java)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra(EXTRA_FROM, from)

		fun open(context: Context, from: String) {
			runCatching { context.startActivity(intent(context, from)) }.onFailure { Diagnostics.count("who_open_fail") }
		}
	}
}

/** [next]: chosen. The names go, then theirs stands alone on the line, and [onNamed] is called. */
@Composable
private fun Names(people: List<Profile>, now: Int, next: Profile?, picture: suspend (String) -> Bitmap?, onChoose: (Profile) -> Unit, onNamed: () -> Unit) {
	val seats = remember { people.map { FocusRequester() } }
	var at by remember { mutableStateOf(now) }
	LaunchedEffect(Unit) { requestWithRetry(seats[now]) }

	var film by remember { mutableStateOf<ImageBitmap?>(null) }
	val light = remember { Animatable(0f) }
	val first = remember { SystemClock.uptimeMillis() }
	LaunchedEffect(at) {
		coroutineScope {
			if (film != null) launch { light.animateTo(0f, tween(LauncherMotion.PanelInOut, easing = LauncherMotion.EaseOut)) }
			// One picture at a time, and only for the name someone stays on.
			if (SystemClock.uptimeMillis() - first > 1_000) delay(250)
			val new = picture(people[at].id)?.asImageBitmap()
			coroutineContext[Job]?.children?.forEach { it.join() }
			film = new
		}
		if (film != null) light.animateTo(FILM, tween(500, easing = LauncherMotion.EaseOut))
	}

	val names = remember { Animatable(1f) }
	val alone = remember { Animatable(0f) }
	LaunchedEffect(next) {
		if (next == null) { alone.snapTo(0f); names.snapTo(1f); return@LaunchedEffect }
		names.animateTo(0f, tween(360, easing = LauncherMotion.EaseOut))
		alone.animateTo(1f, tween(600, easing = LauncherMotion.EaseOut))
		onNamed()
	}

	Box(Modifier.fillMaxSize().background(LauncherColors.Black)) {
		Canvas(Modifier.fillMaxSize()) {
			val image = film ?: return@Canvas
			val seen = light.value * names.value
			if (seen <= 0f) return@Canvas
			drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = seen)
			drawRect(SHADE)
		}
		val many = people.size > 5
		val row = if (many) 63.dp else 74.dp
		val seat = if (many) 54.dp else 60.dp
		val size = if (many) 39.sp else 45.sp
		Column(Modifier.align(Alignment.CenterStart).padding(start = 33.dp).graphicsLayer { alpha = names.value }) {
			people.forEachIndexed { i, person ->
				val interaction = remember { MutableInteractionSource() }
				val focused by interaction.collectIsFocusedAsState()
				LaunchedEffect(focused) { if (focused) at = i }
				val spec = tween<androidx.compose.ui.graphics.Color>(if (focused) LauncherMotion.FocusIn else LauncherMotion.FocusOut, easing = LauncherMotion.EaseOut)
				val under by animateColorAsState(if (focused) LauncherColors.White else LauncherColors.White.copy(alpha = 0f), spec, label = "seat")
				val ink by animateColorAsState(if (focused) LauncherColors.OnFocus else LauncherColors.White, spec, label = "ink")
				Box(Modifier.height(row), contentAlignment = Alignment.CenterStart) {
					Box(
						Modifier.height(seat).background(under, LauncherShapes.Button).focusRequester(seats[i])
							.tvClickable(interaction) { onChoose(person) }.padding(horizontal = 15.dp),
						contentAlignment = Alignment.CenterStart,
					) {
						// The letters with a tail reach further down than the others up.
						BasicText(person.name, Modifier.offset(y = (-1.5).dp), style = LauncherType.ScreenTitle.copy(fontSize = size, lineHeight = size), maxLines = 1, color = { ink })
					}
				}
			}
		}
		val context = LocalContext.current
		if (next != null) {
			val drawing = remember { NameOnLine(context) }
			Canvas(Modifier.fillMaxSize()) {
				drawIntoCanvas { drawing.draw(it.nativeCanvas, this.size.width, this.size.height, next.name, here = alone.value, grown = alone.value) }
			}
		}
	}
}

/** How bright the film behind the names is. */
private const val FILM = 0.62f

/** Dark on the left, where the names are. */
private val SHADE = Brush.horizontalGradient(
	0f to LauncherColors.Black.copy(alpha = 0.87f),
	0.34f to LauncherColors.Black.copy(alpha = 0.53f),
	0.74f to LauncherColors.Black.copy(alpha = 0f),
)
