package io.am.ace.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Light frosted theme inspired by WeChat / QQ Music. */
object C {
    val bgTop = Color(0xFFF2F8F5)
    val bgMid = Color(0xFFEAF2F2)
    val bgBottom = Color(0xFFE0E8EF)
    val text = Color(0xFF16191C)
    val textDim = Color(0xFF5C6670)
    val textFaint = Color(0xFF8C97A1)
    val green = Color(0xFF07C160)
    val greenDark = Color(0xFF059B4E)
    val greenSoft = Color(0xFFE3F7EC)
    val blue = Color(0xFF3B82F6)
    val amber = Color(0xFFD97706)
    val red = Color(0xFFFA5151)
    val white = Color(0xFFFFFFFF)
    val card = Color(0xE6FFFFFF)
    val cardSoft = Color(0xC7FFFFFF)
    val border = Color(0x14000000)
    val line = Color(0x14000000)
    val iconBg = Color(0x0D000000)
    val ghost = Color(0xE6F6F8FA)
    val codeBg = Color(0x0D000000)
}

fun regular(size: Float) = TextStyle(
    fontSize = size.sp, color = C.text, fontWeight = FontWeight.W400, lineHeight = (size * 1.28f).sp,
)

fun medium(size: Float) = TextStyle(
    fontSize = size.sp, color = C.text, fontWeight = FontWeight.W500, lineHeight = (size * 1.25f).sp,
)

fun bold(size: Float) = TextStyle(
    fontSize = size.sp, color = C.text, fontWeight = FontWeight.W700, lineHeight = (size * 1.16f).sp,
)

fun mono(size: Float, color: Color = C.textDim) = TextStyle(
    fontSize = size.sp, color = color, fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.W500, lineHeight = (size * 1.35f).sp,
)

val AmaceBackdropBrush = Brush.linearGradient(
    colors = listOf(C.bgTop, C.bgMid, Color(0xFFE5EDF3), C.bgBottom),
    start = Offset.Zero,
    end = Offset.Infinite,
)

@Composable
fun AmaceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = C.green,
            onPrimary = Color.White,
            secondary = C.blue,
            background = C.bgMid,
            surface = Color.White,
            onSurface = C.text,
            error = C.red,
        ),
        content = content,
    )
}
