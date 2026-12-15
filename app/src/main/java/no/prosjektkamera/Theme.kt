package no.prosjektkamera

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Onsite look: warm neutrals (ivory paper / warm charcoal) with one muted clay accent,
// used sparingly. Serif (Newsreader) only for screen titles; everything else stays sans.
val Clay = Color(0xFFD97757)
private val ClayDeep = Color(0xFFB9583A) // clay dark enough for text and small controls on ivory

val OnsiteLight = lightColorScheme(
    primary = ClayDeep,
    onPrimary = Color.White,
    primaryContainer = Clay,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF6B6A63),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDEAE0),
    onSecondaryContainer = Color(0xFF1F1E1D),
    tertiary = Color(0xFF8A6D3B),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF4ECDF),
    onTertiaryContainer = Color(0xFF4A3A20),
    background = Color(0xFFFAF9F5),
    onBackground = Color(0xFF1F1E1D),
    surface = Color(0xFFFAF9F5),
    onSurface = Color(0xFF1F1E1D),
    surfaceVariant = Color(0xFFECEAE2),
    onSurfaceVariant = Color(0xFF6B6A63),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F4EF),
    surfaceContainer = Color(0xFFF0EEE7),
    surfaceContainerHigh = Color(0xFFEAE8DF),
    surfaceContainerHighest = Color(0xFFE4E1D7),
    outline = Color(0xFFBDBAAE),
    outlineVariant = Color(0xFFE3E0D6),
)

val OnsiteDark = darkColorScheme(
    primary = Color(0xFFE38D6E),
    onPrimary = Color(0xFF2B140B),
    primaryContainer = Clay,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFA6A49B),
    onSecondary = Color(0xFF1F1E1D),
    secondaryContainer = Color(0xFF35332F),
    onSecondaryContainer = Color(0xFFECEAE3),
    tertiary = Color(0xFFD8BD8C),
    onTertiary = Color(0xFF2E2414),
    tertiaryContainer = Color(0xFF3A3224),
    onTertiaryContainer = Color(0xFFEFDFC2),
    background = Color(0xFF1F1E1D),
    onBackground = Color(0xFFECEAE3),
    surface = Color(0xFF1F1E1D),
    onSurface = Color(0xFFECEAE3),
    surfaceVariant = Color(0xFF302F2C),
    onSurfaceVariant = Color(0xFFA6A49B),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFF191817),
    surfaceContainerLow = Color(0xFF242321),
    surfaceContainer = Color(0xFF292826),
    surfaceContainerHigh = Color(0xFF31302D),
    surfaceContainerHighest = Color(0xFF3A3936),
    outline = Color(0xFF5E5C56),
    outlineVariant = Color(0xFF3A3936),
)

val Serif = FontFamily(Font(R.font.newsreader_medium, FontWeight.Medium))

private val OnsiteType = Typography().let { t ->
    fun TextStyle.serif(size: Int, line: Int) = copy(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.2).sp,
    )
    t.copy(
        headlineLarge = t.headlineLarge.serif(32, 38),
        headlineMedium = t.headlineMedium.serif(28, 34),
        headlineSmall = t.headlineSmall.serif(25, 31),
        titleLarge = t.titleLarge.serif(25, 30),
    )
}

/**
 * Onsite's theme, following the user's choice in settings (system, light or dark).
 * Also keeps the status/navigation bar icons readable for the chosen mode.
 */
@Composable
fun OnsiteTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = remember { AppSettings.get(context) }
    val dark = when (settings.theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    LaunchedEffect(dark) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        (context as? ComponentActivity)?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
    MaterialTheme(colorScheme = if (dark) OnsiteDark else OnsiteLight, typography = OnsiteType, content = content)
}
