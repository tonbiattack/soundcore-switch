package com.tonbiattack.soundcoreswitch.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * アプリの配色。
 *
 * 純正アプリの見た目に寄せ、白い面に黒い太字、差し色にシアンを使う。
 * 動的カラー（Material You）は使わない。端末の壁紙によって
 * 接続状態の色（緑/灰）の意味が変わると、状態の判別が難しくなるため。
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF00B8D4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6F7FD),
    onPrimaryContainer = Color(0xFF00363E),
    secondary = Color(0xFF5A6068),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8EBEF),
    onSecondaryContainer = Color(0xFF1A1C1E),
    background = Color(0xFFF2F4F7),
    onBackground = Color(0xFF16181B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF16181B),
    surfaceVariant = Color(0xFFEFF1F4),
    onSurfaceVariant = Color(0xFF5A6068),
    outline = Color(0xFFD5D9DE),
    outlineVariant = Color(0xFFE4E7EB),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3FE0F7),
    onPrimary = Color(0xFF00363E),
    primaryContainer = Color(0xFF004F5A),
    onPrimaryContainer = Color(0xFFA9F0FB),
    secondary = Color(0xFFBEC6CF),
    onSecondary = Color(0xFF282F36),
    secondaryContainer = Color(0xFF3A424A),
    onSecondaryContainer = Color(0xFFDAE2EB),
    background = Color(0xFF121417),
    onBackground = Color(0xFFE6E9EC),
    surface = Color(0xFF1C1F23),
    onSurface = Color(0xFFE6E9EC),
    surfaceVariant = Color(0xFF262A2F),
    onSurfaceVariant = Color(0xFFBEC6CF),
    outline = Color(0xFF3A4046),
    outlineVariant = Color(0xFF2A2F34),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/**
 * 文字の階層。
 *
 * 見出しは太字で大きく、補助文は控えめにする。純正アプリと同様に
 * 「機器名 → 状態 → 操作」の順で目に入るようにする。
 */
private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

/** 角の丸い大きな面と、丸いボタン。純正アプリのカードに合わせる。 */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** 接続状態を表す円の色。色だけに頼らないよう、必ずテキストを併記する。 */
object StatusColors {
    val Connected = Color(0xFF00BFA5)
    val Disconnected = Color(0xFFB0B6BD)
    val Unknown = Color(0xFFF0A400)
}

@Composable
fun SoundcoreSwitchTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
