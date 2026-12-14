package io.am.ace.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Soft mint/sky blurred backdrop (static: cheap to repaint, no scroll jank). */
@Composable
fun AmaceBackdrop(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(AmaceBackdropBrush)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun blob(cx: Float, cy: Float, r: Float, color: Color, alpha: Float) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)),
                        center = Offset(cx, cy), radius = r,
                    ),
                    radius = r, center = Offset(cx, cy),
                )
            }
            blob(w * .12f, h * .10f, w * .85f, Color(0xFF8FE2B4), .42f)
            blob(w * .92f, h * .30f, w * .72f, Color(0xFFA9CDF2), .40f)
            blob(w * .45f, h * .90f, w * .78f, Color(0xFFF6E7CE), .38f)
            blob(w * .60f, h * .52f, w * .66f, Color.White, .55f)
        }
        content()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 24.dp,
    padding: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    var base = modifier
        .shadow(10.dp, shape, clip = false, ambientColor = Color(0x1F000000), spotColor = Color(0x1F000000))
        .clip(shape)
        .background(
            Brush.linearGradient(
                listOf(Color(0xEFFFFFFF), Color(0xD6FFFFFF), Color(0xBFFFFFFF)),
                start = Offset.Zero, end = Offset.Infinite,
            )
        )
        .border(
            1.dp,
            Brush.linearGradient(
                listOf(Color(0xF2FFFFFF), Color(0x14000000), Color(0x66FFFFFF)),
                start = Offset.Zero, end = Offset.Infinite,
            ),
            shape,
        )
    if (onClick != null) base = base.clickable { onClick() }
    Column(base.padding(padding), content = content)
}

@Composable
fun AmaceButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    filled: Boolean = true,
    busy: Boolean = false,
    height: Dp = 48.dp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(height / 2)
    val fg = if (filled) Color.White else C.text
    val base = if (filled) {
        modifier
            .shadow(9.dp, shape, clip = false, ambientColor = C.green.copy(alpha = .45f), spotColor = C.green.copy(alpha = .45f))
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF24CC72), Color(0xFF07B558)), start = Offset.Zero, end = Offset.Infinite))
            .clickable(enabled = !busy) { onClick() }
    } else {
        modifier
            .clip(shape)
            .background(Color(0xECFFFFFF))
            .border(1.dp, Color(0xCCFFFFFF), shape)
            .clickable(enabled = !busy) { onClick() }
    }
    Box(base.height(height).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                if (icon != null) {
                    Icon(icon, null, tint = fg, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(label, style = bold(13f).copy(color = fg), maxLines = 1)
            }
        }
    }
}

@Composable
fun GlassToggle(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val track by animateColorAsState(
        if (checked) C.green else Color(0xFFDCE1E5), tween(180), label = "track",
    )
    val knob by animateFloatAsState(if (checked) 1f else 0f, tween(180), label = "knob")
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .size(52.dp, 30.dp)
            .clip(shape)
            .background(track)
            .border(1.dp, if (checked) C.greenDark.copy(alpha = .6f) else Color(0x0F000000), shape)
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(3.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = 22.dp * knob)
                .size(24.dp)
                .shadow(2.dp, CircleShape)
                .background(Color.White, CircleShape)
        )
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .clip(shape)
            .background(color.copy(alpha = .11f))
            .border(1.dp, color.copy(alpha = .24f), shape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, style = medium(10f).copy(color = color), maxLines = 1)
    }
}

@Composable
fun RoundIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    tint: Color = C.textDim,
    busy: Boolean = false,
) {
    val shape = RoundedCornerShape(15.dp)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(Color(0x12000000))
            .border(1.dp, Color(0x14000000), shape)
            .clickable(enabled = !busy) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = C.green, strokeWidth = 2.dp)
        else Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun CopyChip(onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text("复制", style = regular(8f).copy(color = C.textFaint))
    }
}

fun copyToClipboard(context: Context, text: String): Boolean {
    if (text.isEmpty() || text == "—") return false
    return try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Amace", text))
        true
    } catch (_: Throwable) {
        false
    }
}

@Composable
fun AppIconView(icon: ImageBitmap?, label: String, size: Dp = 46.dp, corner: Dp = 14.dp) {
    val shape = RoundedCornerShape(corner)
    Box(
        Modifier.size(size).clip(shape).background(Color(0x14000000)),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(
                bitmap = icon, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
        } else {
            Text(label.take(1).ifEmpty { "?" }, style = bold(16f).copy(color = C.textDim))
        }
    }
}

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            RoundIconButton(Icons.Filled.ArrowBack, onBack)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = bold(25f))
            if (subtitle != null) {
                Text(
                    subtitle, style = regular(10f).copy(color = C.textFaint),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
fun SectionTitle(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = bold(15f))
        Spacer(Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = regular(9f).copy(color = C.textFaint))
    }
}

@Composable
fun StatTile(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier, corner = 18.dp, padding = 14.dp) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Spacer(Modifier.height(6.dp))
        Text(value, style = bold(21f).copy(color = color), maxLines = 1)
        Text(label, style = regular(9.5f).copy(color = C.textDim), maxLines = 1)
    }
}

@Composable
fun ToastHost(vm: AmaceVm, modifier: Modifier = Modifier) {
    val text = vm.toast
    val seq = vm.toastSeqValue()
    LaunchedEffect(seq, text) {
        if (text != null) {
            delay(2200)
            vm.consumeToast()
        }
    }
    AnimatedVisibility(
        visible = text != null,
        modifier = modifier,
        enter = fadeIn(tween(150)) + slideInVertically(tween(200)) { it / 3 },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(200)) { it / 3 },
    ) {
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .clip(shape)
                .background(Color(0xF21F2327))
                .border(1.dp, if (vm.toastError) C.red.copy(alpha = .55f) else Color(0x33FFFFFF), shape)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text ?: "",
                style = medium(12f).copy(color = if (vm.toastError) Color(0xFFFFC7C7) else Color.White),
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

data class NavItem(val label: String)

val MainNavItems = listOf(NavItem("首页"), NavItem("应用"), NavItem("规则"))

/** Distinct nav glyphs: Home icon, 2x2 app grid, and rule sliders (drawn in Canvas). */
@Composable
private fun NavGlyph(index: Int, tint: Color, size: Dp) {
    if (index == 0) {
        Icon(Icons.Filled.Home, contentDescription = "首页", tint = tint, modifier = Modifier.size(size))
        return
    }
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val s = w / 24f
        if (index == 1) {
            // 2 x 2 grid of rounded squares (apps)
            val cell = 7.4f * s
            val gap = 2.4f * s
            val left = (w - (cell * 2 + gap)) / 2f
            val top = (h - (cell * 2 + gap)) / 2f
            for (jx in 0..1) {
                for (jy in 0..1) {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(left + jx * (cell + gap), top + jy * (cell + gap)),
                        size = Size(cell, cell),
                        cornerRadius = CornerRadius(2.4f * s, 2.4f * s),
                    )
                }
            }
        } else {
            // Three slider rows with knobs (rules / tuning) — clearly different from the grid.
            val stroke = 2.1f * s
            val ys = floatArrayOf(6.5f, 12f, 17.5f)
            val knobs = floatArrayOf(8.5f, 15.5f, 11f)
            for (i in ys.indices) {
                val y = ys[i] * s
                drawLine(
                    color = tint,
                    start = Offset(3.2f * s, y),
                    end = Offset(20.8f * s, y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawCircle(color = tint, radius = 2.7f * s, center = Offset(knobs[i] * s, y))
            }
        }
    }
}

/**
 * Floating capsule nav with a draggable indicator: tap an item, or press and
 * slide left/right to move the green pill across tabs (releases on a tab).
 */
@Composable
fun BottomNav(
    current: Int,
    hideLabels: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val itemW = 60.dp
    val count = MainNavItems.size
    var indicator by remember { mutableStateOf(current.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        if (!dragging) indicator = current.toFloat()
    }
    val capsule = RoundedCornerShape(34.dp)
    Box(
        modifier
            .shadow(14.dp, capsule, clip = false, ambientColor = Color(0x1F000000), spotColor = Color(0x1F000000))
            .clip(capsule)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xEBFFFFFF), Color(0xCCFFFFFF)),
                    start = Offset.Zero, end = Offset.Infinite,
                )
            )
            .border(1.dp, Color(0xE6FFFFFF), capsule)
            .padding(6.dp)
    ) {
        Box(
            Modifier
                .size(itemW * count, 48.dp)
                .pointerInput(Unit) {
                    val itemPx = size.width / count.toFloat()
                    val maxIndex = (count - 1).toFloat()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startIndicator = indicator
                        val startX = down.position.x
                        var moved = false
                        drag(down.id) { change ->
                            val dx = change.position.x - startX
                            if (!moved && abs(dx) > viewConfiguration.touchSlop) moved = true
                            if (moved) {
                                dragging = true
                                indicator = (startIndicator + dx / itemPx).coerceIn(0f, maxIndex)
                                change.consume()
                            }
                        }
                        if (moved) {
                            val target = indicator.roundToInt().coerceIn(0, count - 1)
                            indicator = target.toFloat()
                            dragging = false
                            onSelect(target)
                        } else {
                            val target = (down.position.x / itemPx).toInt().coerceIn(0, count - 1)
                            indicator = target.toFloat()
                            onSelect(target)
                        }
                    }
                }
        ) {
            // Sliding green pill.
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = itemW * indicator)
                    .size(itemW, 48.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF24CC72), Color(0xFF07B558)),
                            start = Offset.Zero, end = Offset.Infinite,
                        )
                    )
            )
            Row(Modifier.fillMaxSize()) {
                MainNavItems.forEachIndexed { index, item ->
                    val active = index == indicator.roundToInt()
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            NavGlyph(
                                index = index,
                                tint = if (active) Color.White else Color(0xFF7A838C),
                                size = if (hideLabels) 24.dp else 21.dp,
                            )
                            if (!hideLabels) {
                                Text(
                                    item.label,
                                    style = medium(8.5f).copy(
                                        color = if (active) Color.White else Color(0xFF7A838C)
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
