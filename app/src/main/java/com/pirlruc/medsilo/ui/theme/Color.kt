package com.pirlruc.medsilo.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Calm clinical palette: deep teal primary, clear blue secondary, cool neutral surfaces.
 * Every Material 3 slot is set so chips/FABs never fall back to baseline purple.
 */
internal val DarkColors =
    darkColorScheme(
        primary = Color(0xFF4FD8EB),
        onPrimary = Color(0xFF00363D),
        primaryContainer = Color(0xFF004F58),
        onPrimaryContainer = Color(0xFF97F0FF),
        secondary = Color(0xFFA3CDFF),
        onSecondary = Color(0xFF00315A),
        secondaryContainer = Color(0xFF00497E),
        onSecondaryContainer = Color(0xFFD2E4FF),
        tertiary = Color(0xFFB1CBD0),
        onTertiary = Color(0xFF1C3438),
        tertiaryContainer = Color(0xFF334B4F),
        onTertiaryContainer = Color(0xFFCDE7EC),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF0A1214),
        onBackground = Color(0xFFE1E3E4),
        surface = Color(0xFF0F1719),
        onSurface = Color(0xFFE1E3E4),
        surfaceVariant = Color(0xFF2C3638),
        onSurfaceVariant = Color(0xFFBFC8CB),
        outline = Color(0xFF899295),
        outlineVariant = Color(0xFF3F484B),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFE1E3E4),
        inverseOnSurface = Color(0xFF2E3132),
        inversePrimary = Color(0xFF006874),
        surfaceDim = Color(0xFF0A1214),
        surfaceBright = Color(0xFF2A3639),
        surfaceContainerLowest = Color(0xFF060D0F),
        surfaceContainerLow = Color(0xFF121A1C),
        surfaceContainer = Color(0xFF172022),
        surfaceContainerHigh = Color(0xFF212B2D),
        surfaceContainerHighest = Color(0xFF2C3638),
        surfaceTint = Color(0xFF4FD8EB),
    )

internal val LightColors =
    lightColorScheme(
        primary = Color(0xFF006874),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF97F0FF),
        onPrimaryContainer = Color(0xFF001F24),
        secondary = Color(0xFF005FA3),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD2E4FF),
        onSecondaryContainer = Color(0xFF001C3A),
        tertiary = Color(0xFF4A6367),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFCDE7EC),
        onTertiaryContainer = Color(0xFF051F23),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFF3F8F9),
        onBackground = Color(0xFF191C1D),
        surface = Color(0xFFF5FAFB),
        onSurface = Color(0xFF191C1D),
        surfaceVariant = Color(0xFFDBE4E6),
        onSurfaceVariant = Color(0xFF3F484B),
        outline = Color(0xFF6F797B),
        outlineVariant = Color(0xFFBFC8CA),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF2E3132),
        inverseOnSurface = Color(0xFFEFF1F2),
        inversePrimary = Color(0xFF4FD8EB),
        surfaceDim = Color(0xFFD5DBDC),
        surfaceBright = Color(0xFFF5FAFB),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFEFF4F5),
        surfaceContainer = Color(0xFFE9EFF0),
        surfaceContainerHigh = Color(0xFFE3E9EA),
        surfaceContainerHighest = Color(0xFFDBE4E6),
        surfaceTint = Color(0xFF006874),
    )
