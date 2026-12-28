package com.musicplayer.android.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

object DarkRefTheme {
    private val DeepDarkInk = Color(0xFF0A0908)
    private val DarkInk = Color(0xFF141210)
    private val LightInk = Color(0xFFFAF7F2)

    @Immutable
    private data class ResolvedPalette(
        val isLightMode: Boolean,
        val backgroundDark: Color,
        val surfaceDark: Color,
        val surfaceCard: Color,
        val surfaceCardElevated: Color,
        val textPrimary: Color,
        val textSecondary: Color,
        val textMuted: Color,
        val hairlineBorder: Color,
        val dividerSubtle: Color,
        val accentAmber: Color,
        val accentPrimary: Color,
        val accentPink: Color,
        val accentCyan: Color,
        val accentMintGlow: Color,
        val artworkOverlayTint: Color,
        val playButtonDark: Color,
        val primaryCtaBg: Color,
        val primaryCtaFg: Color,
        val onAccent: Color,
        val ambientWarmGlow: Color,
        val ambientBronzeGlow: Color,
        val cardOverlayGradient: Brush,
        val topBarFadeGradient: Brush,
        val bottomNavGradient: Brush
    )

    private class PaletteCacheEntry(
        val bg: Color,
        val accent: Color,
        val palette: ResolvedPalette
    )

    @Volatile
    private var cachedEntry: PaletteCacheEntry? = null

    private fun currentPalette(): ResolvedPalette {
        val bg = AppAppearanceStore.effectiveBackgroundColor
        val accent = AppAppearanceStore.effectiveAccentColor
        val existing = cachedEntry
        if (existing != null && existing.bg == bg && existing.accent == accent) {
            return existing.palette
        }
        val resolved = resolvePalette(bg, accent)
        cachedEntry = PaletteCacheEntry(bg, accent, resolved)
        return resolved
    }

    private fun resolvePalette(bg: Color, rawAccent: Color): ResolvedPalette {
        val isLight = bg.luminance() > LIGHT_MODE_LUMINANCE_THRESHOLD
        val (surfaceDark, surfaceCard, surfaceCardElevated) = deriveSurfaceColors(bg)
        val surfaces = listOf(bg, surfaceCard, surfaceCardElevated)

        fun ensureContrast(raw: Color, minRatio: Float): Color {
            if (minContrastAcrossSurfaces(raw, surfaces) >= minRatio) return raw
            val lightTarget = if (minContrastAcrossSurfaces(LightInk, surfaces) >= minRatio) LightInk else Color.White
            val darkTarget = if (minContrastAcrossSurfaces(DarkInk, surfaces) >= minRatio) DarkInk else DeepDarkInk
            val preferredTarget = if (isLight) darkTarget else lightTarget
            val target = when {
                minContrastAcrossSurfaces(preferredTarget, surfaces) >= minRatio -> preferredTarget
                minContrastAcrossSurfaces(darkTarget, surfaces) >= minContrastAcrossSurfaces(Color.White, surfaces) -> darkTarget
                else -> Color.White
            }
            var fraction = 0.16f
            while (fraction <= 0.96f) {
                val candidate = lerp(raw, target, fraction)
                if (minContrastAcrossSurfaces(candidate, surfaces) >= minRatio) return candidate
                fraction += 0.10f
            }
            return target
        }

        val textPrimary = ensureContrast(
            if (isLight) Color(0xFF1B1917) else Color(0xFFF3EFE6),
            4.5f
        )
        val textSecondary = ensureContrast(
            if (isLight) Color(0xFF5D564E) else Color(0xFFA09E97),
            3.5f
        )
        val textMuted = ensureContrast(
            if (isLight) Color(0xFF8B8378) else Color(0xFF6C6B66),
            3.0f
        )
        val accentAmber = ensureContrast(rawAccent, 3.5f)
        val accentPrimary = ensureContrast(
            lerp(accentAmber, if (isLight) DarkInk else LightInk, 0.12f),
            3.5f
        )
        val accentPink = ensureContrast(
            if (isLight) Color(0xFFC44955) else Color(0xFFE06C75),
            3.2f
        )
        val accentCyan = ensureContrast(
            if (isLight) Color(0xFF3E7D77) else Color(0xFF6AA6A0),
            3.2f
        )
        val artworkOverlayTint =
            if (contrastRatio(accentAmber, Color(0xFF111216)) >= 3.5f) accentAmber else Color(0xFFF3EFE6)
        val scrimBase = Color(0xFF141210)

        return ResolvedPalette(
            isLightMode = isLight,
            backgroundDark = bg,
            surfaceDark = surfaceDark,
            surfaceCard = surfaceCard,
            surfaceCardElevated = surfaceCardElevated,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            textMuted = textMuted,
            hairlineBorder = textPrimary.copy(alpha = 0.16f),
            dividerSubtle = textPrimary.copy(alpha = 0.10f),
            accentAmber = accentAmber,
            accentPrimary = accentPrimary,
            accentPink = accentPink,
            accentCyan = accentCyan,
            accentMintGlow = lerp(accentAmber, Color.White, 0.28f),
            artworkOverlayTint = artworkOverlayTint,
            playButtonDark = if (isLight) Color(0xD9FAF6F0) else Color(0xCC181B22),
            primaryCtaBg = textPrimary,
            primaryCtaFg = bestInkOn(textPrimary),
            onAccent = bestInkOn(accentAmber),
            ambientWarmGlow = accentAmber.copy(alpha = if (isLight) 0.14f else 0.16f),
            ambientBronzeGlow = lerp(accentAmber, Color(0xFF3B2818), 0.45f).copy(alpha = if (isLight) 0.08f else 0.09f),
            cardOverlayGradient = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    scrimBase.copy(alpha = 0.30f),
                    scrimBase.copy(alpha = 0.72f),
                    scrimBase.copy(alpha = 0.90f)
                )
            ),
            topBarFadeGradient = Brush.verticalGradient(
                colors = listOf(bg, bg.copy(alpha = 0.88f), Color.Transparent)
            ),
            bottomNavGradient = Brush.verticalGradient(
                colors = listOf(Color.Transparent, bg.copy(alpha = 0.94f), bg)
            )
        )
    }

    internal fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }

    private fun bestInkOn(bg: Color): Color {
        return if (contrastRatio(DarkInk, bg) >= contrastRatio(LightInk, bg)) DarkInk else LightInk
    }

    private fun minContrastAcrossSurfaces(fg: Color, surfaces: List<Color>): Float {
        return surfaces.minOf { contrastRatio(fg, it) }
    }

    val isLightMode: Boolean get() = currentPalette().isLightMode
    val BackgroundDark: Color get() = currentPalette().backgroundDark
    val SurfaceDark: Color get() = currentPalette().surfaceDark
    val SurfaceCard: Color get() = currentPalette().surfaceCard
    val SurfaceCardElevated: Color get() = currentPalette().surfaceCardElevated
    val TextPrimary: Color get() = currentPalette().textPrimary
    val TextSecondary: Color get() = currentPalette().textSecondary
    val TextMuted: Color get() = currentPalette().textMuted
    val HairlineBorder: Color get() = currentPalette().hairlineBorder
    val DividerSubtle: Color get() = currentPalette().dividerSubtle
    val AccentAmber: Color get() = currentPalette().accentAmber
    val AccentPrimary: Color get() = currentPalette().accentPrimary
    val AccentPink: Color get() = currentPalette().accentPink
    val AccentCyan: Color get() = currentPalette().accentCyan
    fun artworkOverlayTint(): Color = currentPalette().artworkOverlayTint
    val AccentMint: Color get() = currentPalette().accentAmber
    val AccentMintGlow: Color get() = currentPalette().accentMintGlow
    val PlayButtonDark: Color get() = currentPalette().playButtonDark
    val PrimaryCtaBg: Color get() = currentPalette().primaryCtaBg
    val PrimaryCtaFg: Color get() = currentPalette().primaryCtaFg
    val OnAccent: Color get() = currentPalette().onAccent
    val AmbientWarmGlow: Color get() = currentPalette().ambientWarmGlow
    val AmbientBronzeGlow: Color get() = currentPalette().ambientBronzeGlow
    val CardOverlayGradient: Brush get() = currentPalette().cardOverlayGradient
    val TopBarFadeGradient: Brush get() = currentPalette().topBarFadeGradient
    val BottomNavGradient: Brush get() = currentPalette().bottomNavGradient
}
