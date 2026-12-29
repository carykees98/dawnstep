package com.carykees.dawnstep

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch

/** "sec" is the font Samsung's apps use, including one picked in the phone's settings. Other phones fall back to their default. */
private val samsung = FontFamily(
    listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
        .map { Font(DeviceFontFamilyName("sec"), weight = it) },
)

private fun TextStyle.samsung() = copy(fontFamily = samsung, letterSpacing = 0.sp)

private val type = Typography().run {
    copy(
        bodyLarge = bodyLarge.samsung(), bodyMedium = bodyMedium.samsung(), bodySmall = bodySmall.samsung(),
        titleMedium = titleMedium.samsung(), headlineSmall = headlineSmall.samsung(),
        labelLarge = labelLarge.samsung(),
    )
}

/** Samsung's look: the phone's own accent colours, on black or light grey, with content in large rounded groups. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) {
        dynamicDarkColorScheme(context).copy(background = Color.Black, surface = Color.Black, surfaceContainer = Color(0xFF1C1C20).copy(alpha = 0.72f)).tinted()
    } else {
        val page = Color(0xFFF2F2F4)
        dynamicLightColorScheme(context).copy(background = page, surface = page, surfaceContainer = Color.White.copy(alpha = 0.78f)).tinted()
    }
    MaterialTheme(colorScheme = colors, typography = type, content = content)
}

/** Text takes on the phone's palette: gently for reading, more for secondary lines. Lightness is kept, so contrast is too. */
private fun ColorScheme.tinted() = copy(
    onSurface = lerp(onSurface, primary, 0.22f),
    onBackground = lerp(onBackground, primary, 0.22f),
    onSurfaceVariant = lerp(onSurfaceVariant, secondary, 0.6f),
)

/**
 * The palette's text and button colours look grey when spread thin, so this keeps the hue and makes it richer.
 * It scales what is there, so a grey palette stays grey.
 */
private fun Color.vivid(dark: Boolean): Color {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(toArgb(), it) }
    return if (dark) Color.hsv(hsv[0], (hsv[1] * 2.6f).coerceAtMost(0.85f), 0.95f)
    else Color.hsv(hsv[0], (hsv[1] * 0.75f).coerceAtMost(0.42f), 1f)
}

/** The page behind every screen: soft clouds of the phone's own colours, drifting slowly. */
@Composable
fun Backdrop(content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val strength = if (dark) 0.46f else 0.85f
    val (first, second, third) = remember(c.primary, c.tertiary, c.secondary, dark) {
        listOf(c.primary, c.tertiary, c.secondary).map { it.vivid(dark) }
    }
    // Holds still by itself when animations are turned off in the phone's settings.
    val turn = rememberInfiniteTransition(label = "backdrop")
        .animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(24_000, easing = LinearEasing)), label = "turn")
    Surface(
        Modifier.fillMaxSize().background(c.background).drawBehind {
            // Read only here, so each frame redraws the clouds without rebuilding the screen.
            val t = turn.value
            fun cloud(color: Color, x: Float, y: Float, radius: Float) {
                val centre = Offset(size.width * x, size.height * y)
                val r = size.width * radius
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = strength), color.copy(alpha = 0f)), centre, r), r, centre)
            }
            // Whole-number speeds, so the loop has no visible seam.
            cloud(first, 0.25f + 0.3f * cos(t), 0.12f + 0.09f * sin(2 * t), 0.95f)
            cloud(second, 0.8f + 0.25f * sin(t), 0.34f + 0.12f * cos(t), 0.85f)
            cloud(third, 0.4f + 0.35f * sin(2 * t + 1f), 0.92f + 0.07f * cos(t), 0.9f)
        },
        color = Color.Transparent, contentColor = c.onSurface, content = content,
    )
}

/** Large text drawn in a sweep of the phone's accent colours. */
@Composable
fun accentText(): Brush = MaterialTheme.colorScheme.let { Brush.linearGradient(listOf(it.primary, it.tertiary)) }

@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainer,
) { Column(content = content) }

@Composable
fun GroupRow(title: String, detail: String? = null, onClick: (() -> Unit)? = null, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 64.dp).padding(horizontal = 22.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, fontSize = 17.sp)
        if (detail != null) Text(detail, fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    end()
}

@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(horizontal = 22.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = IconButton(onClick, Modifier.size(48.dp)) {
    Icon(painterResource(icon), label, Modifier.size(24.dp))
}

/** A page with a back arrow and title, like One UI's inner settings pages. */
@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_back, "Back", onBack)
        Text(title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    }
    content()
}

private const val VISIBLE = 3

/** One spinning column of a time picker. Wraps around when [loop]. */
@Composable
fun Wheel(label: String, items: List<String>, start: Int, loop: Boolean, onPick: (Int) -> Unit) {
    val rows = if (loop) items.size * 2000 else items.size
    val first = if (loop) items.size * 1000 + start else start
    val list = rememberLazyListState(first)
    val scope = rememberCoroutineScope()
    val rowHeight = 68.dp
    val centre by remember {
        derivedStateOf {
            val info = list.layoutInfo
            val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - middle) }?.index ?: first
        }
    }
    LaunchedEffect(centre) { onPick(centre % items.size) }
    LazyColumn(
        Modifier.width(92.dp).height(rowHeight * VISIBLE).clearAndSetSemantics {
            contentDescription = label
            stateDescription = items[centre % items.size]
            customActions = listOf(
                androidx.compose.ui.semantics.CustomAccessibilityAction("Next") { scope.launch { list.animateScrollToItem(centre + 1) }; true },
                androidx.compose.ui.semantics.CustomAccessibilityAction("Previous") { scope.launch { list.animateScrollToItem((centre - 1).coerceAtLeast(0)) }; true },
            )
        },
        state = list, flingBehavior = rememberSnapFlingBehavior(list), contentPadding = PaddingValues(vertical = rowHeight),
    ) {
        items(rows) { i ->
            Box(Modifier.fillMaxWidth().height(rowHeight).clickable { scope.launch { list.animateScrollToItem(i) } }, Alignment.Center) {
                Text(
                    items[i % items.size], fontSize = if (items.size == 2) 24.sp else 44.sp, fontWeight = FontWeight.Medium,
                    color = if (i == centre) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
                )
            }
        }
    }
}
