package de.babymucke.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import de.babymucke.Appearance
import de.babymucke.R

internal data class BlackMidiColors(
    val background: Color,
    val surface: Color,
    val raised: Color,
    val line: Color,
    val text: Color,
    val secondary: Color,
    val dim: Color,
    val cyan: Color,
    val pink: Color,
    val green: Color,
    val amber: Color,
    val red: Color,
) {
    val panel: Color get() = background.copy(alpha = 0.76f)
}

private val dark = BlackMidiColors(
    background = Color(0xFF05060A),
    surface = Color(0xFF10131C),
    raised = Color(0xFF161A26),
    line = Color(0xFF2D3347),
    text = Color(0xFFF3F7FF),
    secondary = Color(0xFF9AA6BF),
    dim = Color(0xFF66708A),
    cyan = Color(0xFF36E6FF),
    pink = Color(0xFFFF4FD8),
    green = Color(0xFF8DFF5A),
    amber = Color(0xFFFFD166),
    red = Color(0xFFFF5A6A),
)

private val light = BlackMidiColors(
    background = Color(0xFFF7F4EC),
    surface = Color(0xFFEEEAE0),
    raised = Color(0xFFFFFFFF),
    line = Color(0xFFC8C3B8),
    text = Color(0xFF151822),
    secondary = Color(0xFF596274),
    dim = Color(0xFF8D94A1),
    cyan = Color(0xFF007B8F),
    pink = Color(0xFFA61E72),
    green = Color(0xFF287A22),
    amber = Color(0xFF986100),
    red = Color(0xFFBA2737),
)

private val darkScheme = darkColorScheme(
    primary = dark.cyan,
    onPrimary = dark.background,
    secondary = dark.pink,
    onSecondary = dark.background,
    background = dark.background,
    onBackground = dark.text,
    surface = dark.surface,
    surfaceContainer = dark.raised,
    surfaceContainerHigh = dark.raised,
    onSurface = dark.text,
    onSurfaceVariant = dark.secondary,
    outline = dark.secondary,
    outlineVariant = dark.line,
    error = dark.red,
    onError = dark.background,
)

private val lightScheme = lightColorScheme(
    primary = light.cyan,
    onPrimary = light.raised,
    secondary = light.pink,
    onSecondary = light.raised,
    background = light.background,
    onBackground = light.text,
    surface = light.surface,
    surfaceContainer = light.raised,
    surfaceContainerHigh = light.raised,
    onSurface = light.text,
    onSurfaceVariant = light.secondary,
    outline = light.secondary,
    outlineVariant = light.line,
    error = light.red,
    onError = light.raised,
)

internal val LocalMidiColors = staticCompositionLocalOf { dark }

@Composable
internal fun BlackMidiTheme(appearance: Appearance, content: @Composable (isDark: Boolean) -> Unit) {
    val isDark = when (appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val colors = if (isDark) dark else light
    val view = LocalView.current
    SideEffect {
        if (!view.isInEditMode) {
            view.context.activity()?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
                // Vor Android 10 zeichnet die App die Navigationsleiste einfarbig.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = colors.surface.toArgb()
                }
            }
        }
    }

    CompositionLocalProvider(LocalMidiColors provides colors) {
        MaterialTheme(colorScheme = if (isDark) darkScheme else lightScheme) {
            content(isDark)
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private val grayscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

@Composable
internal fun MidiBackdrop(isDark: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalMidiColors.current
    val texture = painterResource(R.drawable.bg_cyber)
    Box(modifier.background(colors.background)) {
        // Wie auf dem iPhone rahmt die gespiegelte Textur den Inhalt oben und unten.
        Column(Modifier.fillMaxSize()) {
            repeat(2) { half ->
                Image(
                    painter = texture,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = if (isDark) 1f else 0.16f,
                    colorFilter = if (isDark) null else grayscale,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .graphicsLayer { scaleY = if (half == 0) 1f else -1f },
                )
            }
        }
        if (isDark) {
            Box(Modifier.fillMaxSize().background(colors.background.copy(alpha = 0.28f)))
        }
    }
}

@Composable
internal fun MidiText(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = LocalMidiColors.current.text,
    weight: FontWeight = FontWeight.Normal,
    monospace: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontSize = size,
            fontWeight = weight,
            lineHeight = size * 1.2f,
        ),
    )
}

@Composable
internal fun MidiDivider() {
    HorizontalDivider(color = LocalMidiColors.current.line)
}

@Composable
internal fun MidiSectionHeader(
    title: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            title()
        }
        actions()
    }
    MidiDivider()
}

private val iconShape = RoundedCornerShape(7.dp)

@Composable
internal fun MidiIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    active: Boolean = false,
    playback: Boolean = false,
    tint: Color = LocalMidiColors.current.text,
) {
    val colors = LocalMidiColors.current
    val iconColor = when {
        !enabled -> colors.dim
        filled -> colors.background
        else -> tint
    }
    val fill = when {
        filled -> tint
        active -> tint.copy(alpha = 0.16f)
        playback -> colors.raised.copy(alpha = 0.68f)
        else -> colors.raised
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(iconShape)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(if (playback) 36.dp else 30.dp)
                .clip(iconShape)
                .background(fill)
                .border(1.dp, if (enabled) tint.copy(alpha = 0.5f) else colors.line, iconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(if (playback) 20.dp else 17.dp),
            )
        }
    }
}

internal fun Modifier.selectionChrome(selected: Boolean, accent: Color, raised: Color): Modifier {
    val shape = RoundedCornerShape(6.dp)
    val clipped = clip(shape)
    if (!selected) return clipped
    return clipped
        .background(raised.copy(alpha = 0.92f))
        .border(1.dp, accent.copy(alpha = 0.6f), shape)
        .drawBehind { drawRect(accent, size = Size(2.dp.toPx(), size.height)) }
}
