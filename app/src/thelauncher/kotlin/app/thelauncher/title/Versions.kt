package app.thelauncher.title

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.home.requestWithRetry
import app.thelauncher.stream.Badges
import app.thelauncher.stream.Candidate
import app.thelauncher.stream.Found
import app.thelauncher.stream.Release
import app.thelauncher.stream.Title
import app.thelauncher.stream.TvAbilities
import kotlinx.coroutines.CancellationException
import nl.ndat.tvlauncher.R

/** Why someone would pick a version, in the order they're offered. */
internal enum class Reason(val text: Int) {
	RECOMMENDED(R.string.versions_recommended), SOUND(R.string.versions_best_sound), LONGER(R.string.versions_longer_cut), LARGEST(R.string.versions_largest)
}

/** At most four versions, each for a reason that's true of it, and no file twice. [ready]: best first. */
internal fun reasons(ready: List<Candidate>, usual: Int?, tv: TvAbilities): List<Pair<Reason, Candidate>> {
	val best = ready.firstOrNull() ?: return emptyList()
	val chosen = mutableListOf(Reason.RECOMMENDED to best)
	fun offer(reason: Reason, c: Candidate?) { if (c != null && chosen.none { it.second.key == c.key }) chosen += reason to c }
	ready.maxByOrNull { sound(it.release, tv) }?.takeIf { sound(it.release, tv) > sound(best.release, tv) }?.let { offer(Reason.SOUND, it) }
	if (!best.release.longer(usual)) offer(Reason.LONGER, ready.firstOrNull { it.release.longer(usual) })
	offer(Reason.LARGEST, ready.maxByOrNull { it.release.size ?: 0L }?.takeIf { (it.release.size ?: 0L) > (best.release.size ?: Long.MAX_VALUE) })
	return chosen
}

/** How good it sounds on this TV; what it can't play counts for nothing. */
private fun sound(r: Release, tv: TvAbilities): Int {
	if (!tv.canHear(r)) return -1
	val lossless = r.audio.any { (it == "truehd" || it == "dts" || it == "flac") && tv.plays(it) }
	val format = when {
		r.atmos && tv.hearsAtmos(if ("truehd" in r.audio) "truehd" else "eac3") -> 40
		lossless -> 30
		"eac3" in r.audio && tv.plays("eac3") -> 20
		"ac3" in r.audio && tv.plays("ac3") -> 15
		else -> 0
	}
	return format + when (r.channels) { "7.1" -> 8; "5.1" -> 6; else -> 0 }
}

/** The versions that can play now: a few in plain words, then all of them. */
@Composable
internal fun Versions(title: Title, onPick: (Candidate) -> Unit, onClose: () -> Unit) {
	val context = LocalContext.current
	var found by remember { mutableStateOf<Found?>(null) }
	var failed by remember { mutableStateOf(false) }
	var choosing by remember { mutableStateOf(false) }
	var all by remember { mutableStateOf(false) }
	var at by remember { mutableStateOf(0) }
	LaunchedEffect(title) {
		try {
			// The list fills up as sources answer, but never under the hands of someone already choosing.
			Repos.streamFinder(context).updates(title).collect { if (!choosing && (it.ready.isNotEmpty() || it.complete)) found = it }
			if (found == null) failed = true
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			failed = true
		}
	}
	BackHandler { if (all) { all = false; at = 0 } else onClose() }
	val first = remember { FocusRequester() }
	val list = found?.ready.orEmpty().take(40)
	val picked = remember(found) { found?.let { reasons(it.ready, title.usualMinutes, it.tv) }.orEmpty() }
	val rows = if (list.isEmpty()) 1 else if (all) list.size else picked.size + 1
	LaunchedEffect(found == null, failed, list.isEmpty(), all) { at = 0; requestWithRetry(first) }
	Column(
		Modifier.fillMaxSize().padding(24.dp).onPreviewKeyEvent { e ->
			if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
			when (e.key) {
				// The page behind keeps still while the panel is open.
				Key.DirectionLeft, Key.DirectionRight -> true
				Key.DirectionUp -> { choosing = true; at == 0 }
				Key.DirectionDown -> { choosing = true; at >= rows - 1 }
				else -> false
			}
		},
	) {
		BasicText(L10n.tr(if (all) R.string.versions_all else R.string.title_versions), Modifier.padding(bottom = 16.dp), style = LauncherType.PanelTitle, color = { LauncherColors.TextPrimary })
		when {
			list.isEmpty() -> {
				// Focusable, so Back reaches this panel while it's still looking.
				val source = remember { MutableInteractionSource() }
				BasicText(
					L10n.tr(when { failed -> R.string.player_failed; found == null -> R.string.title_looking; else -> R.string.player_nothing_ready }),
					Modifier.focusRequester(first).tvClickable(source, onClick = onClose),
					style = LauncherType.Body, color = { LauncherColors.TextSecondary },
				)
			}
			all -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
				itemsIndexed(list) { i, c ->
					VersionRow(facts(c, title.usualMinutes, true).ifEmpty { c.name }, null, c.videoName, (if (i == 0) Modifier.focusRequester(first) else Modifier).onFocusChanged { if (it.isFocused) at = i }) { onPick(c) }
				}
			}
			else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
				picked.forEachIndexed { i, (reason, c) ->
					VersionRow(L10n.tr(reason.text), facts(c, title.usualMinutes, false), c.videoName, (if (i == 0) Modifier.focusRequester(first) else Modifier).onFocusChanged { if (it.isFocused) at = i }) {
						Diagnostics.count("versions_" + reason.name.lowercase())
						onPick(c)
					}
				}
				AllRow(Modifier.padding(top = 8.dp).onFocusChanged { if (it.hasFocus) at = picked.size }) { Diagnostics.count("versions_all"); choosing = true; all = true }
			}
		}
	}
}

/** What someone chooses by. [long]: also the codec, for those who know what it is. */
private fun facts(c: Candidate, usualMinutes: Int?, long: Boolean): String {
	val r = c.release
	return listOfNotNull(
		r.cutName(usualMinutes)?.let { cut ->
			// How much longer says more than the name.
			val name = L10n.tr(when (cut) { "director" -> R.string.cut_director; "final" -> R.string.cut_final; "uncut" -> R.string.cut_uncut; else -> R.string.cut_extended })
			val more = r.minutes?.let { m -> usualMinutes?.let { m - it } }?.takeIf { it > 4 }
			if (more != null) "$name (+$more min)" else name
		},
		r.height?.let { if (it >= 2160) "4K" else "${it}p" },
		if (r.hdr) (if (r.dolbyVisionOnly) "Dolby Vision" else "HDR") else null,
		r.codec?.takeIf { long }?.let { when (it) { "hevc" -> "H.265"; "avc" -> "H.264"; else -> "AV1" } },
		listOfNotNull(if (r.atmos) "Atmos" else Badges.soundName(r) ?: r.audio.firstOrNull()?.uppercase(), r.channels).joinToString(" ").ifEmpty { null },
		r.size?.let { String.format(if (L10n.serbian) java.util.Locale.GERMANY else java.util.Locale.ROOT, "%.1f GB", it / 1_073_741_824.0) },
	).joinToString(", ")
}

/** The file's own name only while it's highlighted: it means nothing to most people. */
@Composable
private fun VersionRow(name: String, facts: String?, file: String, modifier: Modifier, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	val focused by source.collectIsFocusedAsState()
	Column(
		modifier.fillMaxWidth().seat(progress = { progress }).tvClickable(source, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
	) {
		BasicText(name, style = LauncherType.Button.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
		if (!facts.isNullOrEmpty()) BasicText(facts, Modifier.padding(top = 1.dp), style = LauncherType.CardSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { lerp(LauncherColors.TextSecondary, LauncherColors.OnFocus.copy(alpha = 0.7f), progress) })
		if (focused) BasicText(file, Modifier.padding(top = 2.dp), style = LauncherType.CardSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.OnFocus.copy(alpha = 0.55f) })
	}
}

@Composable
private fun AllRow(modifier: Modifier, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Row(
		modifier.fillMaxWidth().height(LauncherSpacing.ButtonHeight + 6.dp).seat { progress }.tvClickable(source, onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		BasicText(L10n.tr(R.string.versions_all), Modifier.weight(1f), style = LauncherType.Button, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
		Image(LauncherIcons.Forward, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)))
	}
}

private fun Modifier.seat(progress: () -> Float): Modifier =
	drawBehind { drawRoundRect(lerp(LauncherColors.OnPanel, LauncherColors.White, progress()), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
