package com.wingman.canopy

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/*
 * Canopy's website tokens (src/styles.css): navy neutrals, the Ambulando kit's violet primary and lilac emphasis,
 * and orange only for attention (unread badge, zaps, warnings).
 */
object Palette {
    val bg = Color(0xff0a0f1e)
    val surface = Color(0xff0f162a)
    val raised = Color(0xff151d35)
    val raisedHover = Color(0xff1a2340)
    val fill = Color(0xff1c2545)
    val fg = Color(0xfff2f4fa)
    val fg2 = Color(0xffccd2e3)
    val muted = Color(0xff929bb8)
    val faint = Color(0xff5b6585)
    val border = Color(0xff212a49)
    val borderStrong = Color(0xff313c63)
    val primary = Color(0xff6e56cf)
    val onPrimary = Color.White
    val lilac = Color(0xffcdabfe)
    val accentBg = Color(0xff241f45)
    val accentFg = Color(0xffc6bbff)
    val attn = Color(0xfffe7141)
    val warn = Color(0xffff9f7a)
    val warnBg = Color(0xff3d2016)
    val ok = Color(0xffa4d1b5)
    val risk = Color(0xfffca59d)
    val riskBg = Color(0xff411710)
}

val Accent = Palette.accentFg
val Muted = Palette.muted
val Background = Palette.bg

private fun geist(weight: Int, mono: Boolean = false) =
    Font(
        if (mono) R.font.geist_mono else R.font.geist,
        FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )

val Geist = FontFamily(geist(400), geist(500), geist(600), geist(700))
val GeistMono = FontFamily(geist(400, true), geist(500, true))
private val Newsreader = FontFamily(Font(R.font.newsreader))

/** Device-local reading preferences, the same choices and storage scope as the website's "Text and display". */
data class DisplayPreferences(
    val size: String = "default",
    val spacing: String = "default",
    val typeface: String = "geist",
) {
    val px get() = TEXT_SIZES.find { it.first == size }?.third ?: 16
    val leading get() = SPACINGS.find { it.first == spacing }?.third?.first ?: 1.55f
    val space get() = SPACINGS.find { it.first == spacing }?.third?.second ?: 1f

    fun json() = JSONObject().put("size", size).put("spacing", spacing).put("typeface", typeface).toString()

    companion object {
        val TEXT_SIZES = listOf(
            Triple("smallest", "Smallest", 14),
            Triple("small", "Small", 15),
            Triple("default", "Default", 16),
            Triple("large", "Large", 18),
            Triple("largest", "Largest", 20),
        )
        val SPACINGS = listOf(
            Triple("compact", "Compact", 1.42f to 0.85f),
            Triple("default", "Default", 1.55f to 1f),
            Triple("relaxed", "Relaxed", 1.72f to 1.15f),
        )
        /** Interface chrome stays sans; Serif changes only reading text (notes, quotes, highlights). */
        val TYPEFACES = listOf("geist" to "Geist", "system" to "System", "serif" to "Serif")

        fun parse(text: String): DisplayPreferences = runCatching {
            val j = JSONObject(text)
            DisplayPreferences(
                j.optString("size").takeIf { v -> TEXT_SIZES.any { it.first == v } } ?: "default",
                j.optString("spacing").takeIf { v -> SPACINGS.any { it.first == v } } ?: "default",
                j.optString("typeface").takeIf { v -> TYPEFACES.any { it.first == v } } ?: "geist",
            )
        }.getOrDefault(DisplayPreferences())
    }
}

val LocalDisplay = staticCompositionLocalOf { DisplayPreferences() }

/** Spacing step scaled by the line-spacing preference (the website's --space). */
@Composable
@ReadOnlyComposable
fun space(value: Int): Dp = (value * LocalDisplay.current.space).dp

/** Text size for reading prose, used by note bodies and previews. */
@Composable
@ReadOnlyComposable
fun readingStyle(): TextStyle {
    val d = LocalDisplay.current
    val family = when (d.typeface) { "serif" -> Newsreader; "system" -> FontFamily.Default; else -> Geist }
    val size = d.px.sp
    return TextStyle(fontFamily = family, fontSize = size, lineHeight = (d.px * d.leading).sp, color = Palette.fg)
}

private fun typography(d: DisplayPreferences): Typography {
    val family = if (d.typeface == "system") FontFamily.Default else Geist
    val factor = d.px / 16f
    // Nothing a person must read goes below 12sp, whatever the size preference.
    fun size(base: Float): TextUnit = maxOf(12f, base * factor).sp
    fun style(base: Float, weight: Int, tight: Boolean = false) = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight(weight),
        fontSize = size(base),
        lineHeight = (maxOf(12f, base * factor) * if (tight) 1.25f else d.leading).sp,
        letterSpacing = if (tight) (-0.02).em else 0.sp,
    )
    return Typography(
        displaySmall = style(28f, 600, true),
        headlineLarge = style(26f, 600, true),
        headlineMedium = style(22f, 600, true),
        headlineSmall = style(19f, 600, true),
        titleLarge = style(18f, 600, true),
        titleMedium = style(16f, 600),
        titleSmall = style(14f, 500),
        bodyLarge = style(16f, 400),
        bodyMedium = style(15f, 400),
        bodySmall = style(13f, 400),
        labelLarge = style(14f, 500),
        labelMedium = style(13f, 500),
        labelSmall = style(12f, 500),
    )
}

@Composable
fun CanopyTheme(display: DisplayPreferences = DisplayPreferences(), content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        // Text actions, links and focus use the light lilac; filled buttons use the saturated violet (filledButton).
        primary = Palette.accentFg,
        onPrimary = Palette.bg,
        primaryContainer = Palette.accentBg,
        onPrimaryContainer = Palette.accentFg,
        secondary = Palette.lilac,
        onSecondary = Palette.bg,
        secondaryContainer = Palette.accentBg,
        onSecondaryContainer = Palette.accentFg,
        tertiary = Palette.attn,
        onTertiary = Color(0xff1a0d07),
        background = Palette.bg,
        onBackground = Palette.fg,
        surface = Palette.surface,
        onSurface = Palette.fg,
        surfaceVariant = Palette.fill,
        onSurfaceVariant = Palette.fg2,
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Palette.bg,
        surfaceContainerLow = Palette.surface,
        surfaceContainer = Palette.surface,
        surfaceContainerHigh = Palette.raised,
        surfaceContainerHighest = Palette.fill,
        inverseSurface = Palette.fg,
        inverseOnSurface = Palette.bg,
        inversePrimary = Palette.primary,
        outline = Palette.borderStrong,
        outlineVariant = Palette.border,
        error = Palette.risk,
        onError = Palette.bg,
        errorContainer = Palette.riskBg,
        onErrorContainer = Palette.risk,
        scrim = Color(0xcc05080f),
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(6.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(12.dp),
        extraLarge = RoundedCornerShape(16.dp),
    )
    CompositionLocalProvider(LocalDisplay provides display) {
        MaterialTheme(colorScheme = scheme, typography = typography(display), shapes = shapes, content = content)
    }
}

/** Website primary button: saturated violet with white text. */
@Composable
fun filledButton() = ButtonDefaults.buttonColors(
    containerColor = Palette.primary,
    contentColor = Palette.onPrimary,
    disabledContainerColor = Palette.fill,
    disabledContentColor = Palette.muted,
)

/** The voxel Canopy icon (public/brand/voxel master, rendered for in-app use). */
@Composable
fun CanopyMark(size: Int) {
    Image(
        painterResource(R.drawable.canopy_voxel),
        contentDescription = null,
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.22f).dp)),
    )
}
