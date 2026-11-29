package app.thelauncher.designsystem

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Shapes
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/**
 * The Launcher's theme. Maps our tokens onto tv-material so upstream components that still use
 * MaterialTheme pick up black, our fonts and shapes too.
 */
@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
	MaterialTheme(
		colorScheme = darkColorScheme(
			background = LauncherColors.Black,
			surface = LauncherColors.Black,
			onBackground = LauncherColors.TextPrimary,
			onSurface = LauncherColors.TextPrimary,
			onSurfaceVariant = LauncherColors.TextSecondary,
			surfaceVariant = LauncherColors.Tile,
			primary = LauncherColors.White,
			onPrimary = LauncherColors.OnFocus,
			border = LauncherColors.FocusRing,
		),
		shapes = Shapes(
			small = LauncherShapes.Card,
			medium = LauncherShapes.Card,
			large = LauncherShapes.Panel,
		),
		typography = Typography(
			displayMedium = LauncherType.HeroTitle,
			headlineMedium = LauncherType.ScreenTitle,
			titleMedium = LauncherType.SectionTitle,
			titleSmall = LauncherType.CardTitle,
			bodyMedium = LauncherType.Body,
			bodySmall = LauncherType.CardSubtitle,
			labelLarge = LauncherType.Button,
			labelMedium = LauncherType.Label,
		),
	) {
		CompositionLocalProvider(LocalOverscrollFactory provides null, content = content)
	}
}
