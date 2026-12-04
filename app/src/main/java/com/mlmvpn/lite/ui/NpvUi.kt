package com.mlmvpn.lite.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// ------------------------------------------------------------------ language helpers

/** Persian when the phone (or the app) speaks Persian; else English. */
fun tr(fa: String, en: String): String = if (Locale.getDefault().language == "fa") fa else en

/** Persian digits when the app speaks Persian. */
fun fa(n: Int): String = fa(n.toString())

fun fa(s: String): String =
    if (Locale.getDefault().language != "fa") s
    else s.map { c -> if (c in '0'..'9') '۰' + (c - '0') else c }.joinToString("")

/** Delay colour bands: green under 300 ms, yellow under 800, orange above. */
@Composable
fun delayColor(ms: Long) = when { ms < 300 -> Ios.Green; ms < 800 -> Ios.Yellow; else -> Ios.Orange }

/** The measured delay, as the small capsule both pages show. */
@Composable
fun DelayCapsule(ms: Long) {
    val c = delayColor(ms)
    Text(
        fa(ms.toInt()) + " ms", color = c, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.15f)).padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

// ------------------------------------------------------------------ insets

/** Provided by the activity root; see MainActivity. */
val LocalSystemTopPadding = androidx.compose.runtime.staticCompositionLocalOf { 0.dp }
val LocalSystemBottomPadding = androidx.compose.runtime.staticCompositionLocalOf { 0.dp }

/**
 * How much room a screen must leave at the top of its own scrolling content, so its first item
 * stays clear of the status bar and of the floating bar.
 */
val LocalContentTopInset = androidx.compose.runtime.staticCompositionLocalOf { 0.dp }

/** The window's size in pixels, measured by the activity root. */
val LocalWindowSizePx = androidx.compose.runtime.staticCompositionLocalOf { androidx.compose.ui.unit.IntSize.Zero }

// ------------------------------------------------------------------ the iOS palette

/**
 * The iOS Settings palette, on the app's dark glass. The numbers are iOS's own for dark mode --
 * label, secondaryLabel, separator, the grouped card and the system accent set.
 */
object Ios {

    val Card: Color get() = Color(0xFF1C1C1E)

    /** What the grouped cards actually use: slightly translucent, so the backdrop stays present. */
    val CardOverWallpaper: Color get() = Color(0xFF1C1C1E).copy(alpha = 0.82f)

    /** Dialogs and modal sheets: denser than the cards, on purpose. */
    val DialogSurface: Color get() = Color(0xFF1C1C1E).copy(alpha = 0.97f)

    val Separator: Color get() = Color.White.copy(alpha = 0.13f)

    /** White. Every surface sits on a dark backdrop, so white is the only label colour. */
    val Label: Color get() = Color(0xFFFFFFFF)

    val SecondaryLabel: Color get() = Color.White.copy(alpha = 0.62f)

    val Chevron: Color get() = Color.White.copy(alpha = 0.32f)

    val Destructive: Color get() = Color(0xFFFF453A)

    val Blue: Color get() = Color(0xFF0A84FF)
    val Green: Color get() = Color(0xFF32D74B)
    val Indigo: Color get() = Color(0xFF5E5CE6)
    val Orange: Color get() = Color(0xFFFF9F0A)
    val Pink: Color get() = Color(0xFFFF375F)
    val Purple: Color get() = Color(0xFFBF5AF2)
    val Red: Color get() = Color(0xFFFF453A)
    val Teal: Color get() = Color(0xFF64D2FF)
    val Yellow: Color get() = Color(0xFFFFD60A)
    val Gray: Color get() = Color(0xFF8E8E93)
}

// ------------------------------------------------------------------ glass

/** Off for phones that cannot afford an offscreen layer per page. */
private val liteRendering: Boolean by lazy {
    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P || Runtime.getRuntime().maxMemory() < 200L * 1024 * 1024
}

/**
 * Frosted glass, the way iOS does it, on the app's dark backdrop: a dark tint so text has
 * something stable to sit on, a milky wash that makes it read as glass rather than as a dark
 * pane, and the hairline rim iOS catches on the top of every glass surface.
 */
fun Modifier.frostedGlass(shape: Shape): Modifier {
    val tint = Color.Black.copy(alpha = 0.34f)
    val wash = Color.White.copy(alpha = 0.08f)
    // v2: the rim catches the violet aurora instead of plain white.
    val rim = Color(0xFFB7A6FF).copy(alpha = 0.18f)
    return this
        .clip(shape)
        .drawBehind { drawRect(tint); drawRect(wash) }
        .border(0.7.dp, rim, shape)
}

/**
 * Fades the top and bottom few dp of a scrolling surface to nothing, so content passing under the
 * clock or the navigation bar dissolves instead of ending on a hard line. A `DstIn` gradient over
 * an offscreen buffer.
 */
fun Modifier.fadingEdges(top: Dp, bottom: Dp): Modifier = if (liteRendering) this else this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val topPx = top.toPx()
        if (topPx > 0f) {
            drawRect(
                brush = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = topPx),
                size = Size(size.width, topPx),
                blendMode = BlendMode.DstIn,
            )
        }
        val bottomPx = bottom.toPx()
        if (bottomPx > 0f) {
            drawRect(
                brush = Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - bottomPx, endY = size.height),
                topLeft = Offset(0f, size.height - bottomPx),
                size = Size(size.width, bottomPx),
                blendMode = BlendMode.DstIn,
            )
        }
    }

// ------------------------------------------------------------------ the settings pieces

/**
 * The pieces an iOS Settings screen is made of: inset grouped cards, separators that start after
 * the glyph rather than at the card edge, and a value shown in grey on the trailing side before
 * the chevron. The numbers are the ones iOS actually uses (7pt corner on the glyph, 44pt minimum
 * row height, separator inset past the icon).
 */
private val GlyphShape = RoundedCornerShape(8.dp)

/** Section caption above a card, in iOS's small grey style. */
@Composable
fun SettingsSectionHeader(text: String, horizontal: Dp = 20.dp) {
    Text(
        text = text,
        color = Ios.SecondaryLabel,
        fontSize = 13.sp,
        modifier = Modifier.padding(start = horizontal, end = horizontal, top = 26.dp, bottom = 7.dp),
    )
}

/**
 * One inset grouped card. Children are rows; separators between them are drawn by the card so a
 * row never has to know whether it is the last one.
 */
@Composable
fun SettingsGroup(
    modifier: Modifier = Modifier,
    horizontal: Dp = 16.dp,
    content: @Composable SettingsGroupScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontal)
            .frostedGlass(RoundedCornerShape(22.dp)),
    ) {
        SettingsGroupScopeImpl(this).content()
    }
}

interface SettingsGroupScope {
    @Composable fun Separator()
}

private class SettingsGroupScopeImpl(
    private val column: ColumnScope,
) : SettingsGroupScope {
    @Composable
    override fun Separator() {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // Starts past the glyph, exactly as iOS does: 16 padding + 29 icon + 12 gap.
                .padding(start = 57.dp)
                .height(0.5.dp)
                .background(Ios.Separator)
        )
    }
}

/** The tinted rounded-square glyph on the leading edge of a row. */
@Composable
fun SettingsGlyph(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(29.dp)
            .clip(GlyphShape)
            .background(
                Brush.verticalGradient(
                    listOf(lerp(tint, Color.White, 0.10f), lerp(tint, Color.Black, 0.10f))
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun RowChevron() {
    Icon(
        Icons.Default.ChevronRight,
        contentDescription = null,
        tint = Ios.Chevron,
        modifier = Modifier
            .size(18.dp)
            // The chevron always points the way navigation goes, which is leftward in Persian.
            .scale(
                scaleX = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f,
                scaleY = 1f,
            ),
    )
}

@Composable
private fun RowFrame(
    icon: ImageVector?,
    tint: Color,
    onClick: (() -> Unit)?,
    trailing: @Composable () -> Unit,
    label: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsGlyph(icon, tint)
            Spacer(Modifier.width(12.dp))
        }
        Box(modifier = Modifier.weight(1f)) { label() }
        trailing()
    }
}

/**
 * A row that IS an action rather than a value: label, leading glyph, optional spinner.
 *
 * WHITE by default, not the accent: colour here means STATE -- a health lamp, a latency band, a
 * destructive action -- so an ordinary action is white like the rows above it, and the ones that
 * pass a tint are the ones actually saying something.
 */
@Composable
fun SettingsActionRow(
    label: String,
    icon: ImageVector,
    tint: Color = Ios.Label,
    /** The label's colour, when it should not follow the glyph. */
    labelColor: Color? = null,
    busy: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val live = enabled && !busy
    val shade = if (live) tint else Ios.SecondaryLabel
    val words = if (live) (labelColor ?: tint) else Ios.SecondaryLabel
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (live) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = shade, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = words, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = shade,
                strokeWidth = 2.dp,
            )
        }
    }
}

/** The grey explanatory paragraph iOS puts under a group. */
@Composable
fun SettingsFooter(text: String) {
    Text(
        text,
        color = Ios.SecondaryLabel,
        fontSize = 13.sp,
        lineHeight = 21.sp,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp),
    )
}

/** A row that navigates: label, optional grey value, chevron. */
@Composable
fun SettingsRow(
    title: String,
    icon: ImageVector? = null,
    tint: Color = Ios.Gray,
    value: String? = null,
    subtitle: String? = null,
    titleColor: Color = Ios.Label,
    showChevron: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    RowFrame(
        icon = icon,
        tint = tint,
        onClick = onClick,
        trailing = {
            if (value != null) {
                Text(
                    value,
                    color = Ios.SecondaryLabel,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = if (showChevron) 6.dp else 0.dp),
                )
            }
            if (showChevron) RowChevron()
        },
        label = {
            Column {
                Text(title, color = titleColor, fontSize = 16.sp)
                if (subtitle != null) {
                    Text(subtitle, color = Ios.SecondaryLabel, fontSize = 12.sp)
                }
            }
        },
    )
}

// ------------------------------------------------------------------ the screen scaffold

/**
 * The screen scaffold every NPV page sits on: a floating navigation bar over a scrolling column,
 * the iOS large title that drifts inward as the page is pulled, and content that fades out under
 * the clock instead of stopping at a hard line.
 */
@Composable
fun IosScreen(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String? = null,
    /**
     * iOS's large title: leading-aligned, heavy, and part of the scrolling content rather than the
     * bar. A page uses this OR [title], not both.
     */
    largeTitle: String? = null,
    modifier: Modifier = Modifier,
    /**
     * Off when the page supplies its OWN scrolling list. A LazyColumn measured inside a vertically
     * scrolling Column gets infinite height and crashes, so a page with a long list turns this off
     * and scrolls itself.
     */
    scrollable: Boolean = true,
    /** The control on the trailing edge of the navigation bar -- iOS's "Edit" slot. */
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val topInset = LocalContentTopInset.current
    val bottomInset = LocalSystemBottomPadding.current
    val hasBar = title != null || onBack != null || trailing != null
    val barHeight = if (hasBar) 44.dp else 0.dp

    val scrollState = rememberScrollState()
    val maxPull = with(LocalDensity.current) { 96.dp.toPx() }

    // How far past the top the page has been pulled, in pixels. Held in a plain float so every
    // touch move lands on the frame it arrives on; only the release is animated.
    var pull by remember { mutableFloatStateOf(0f) }
    // Whether a released pull keeps the title where it travelled to.
    var latched by remember { mutableStateOf(false) }

    val overscroll = remember(maxPull) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Scrolling back up gives the pull back first, and drops the latch.
                if (available.y < 0f && pull > 0f) {
                    val used = minOf(-available.y, pull)
                    pull -= used
                    latched = false
                    return Offset(0f, -used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y > 0f && scrollState.value == 0) {
                    // Damped, and damped harder the further it goes.
                    val room = 1f - (pull / maxPull)
                    pull = (pull + available.y * 0.5f * room).coerceIn(0f, maxPull)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull <= 0f) return Velocity.Zero
                val target = if (pull / maxPull > 0.45f) maxPull else 0f
                latched = target > 0f
                animate(pull, target, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ ->
                    pull = v
                }
                return available
            }
        }
    }

    // Everything the travel drives comes from this one number.
    val travel = if (maxPull > 0f) (pull / maxPull).coerceIn(0f, 1f) else 0f

    // Released the latch by scrolling? Then close the gap too.
    LaunchedEffect(latched, scrollState.value) {
        if (!latched && scrollState.value > 0 && pull > 0f) {
            animate(pull, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ ->
                pull = v
            }
        }
    }

    // The bar FLOATS over the scroll rather than sitting above it, and the scroll fades out across
    // exactly the height it can reach.
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .fadingEdges(top = topInset + barHeight, bottom = bottomInset + 24.dp)
                .then(if (scrollable) Modifier.nestedScroll(overscroll) else Modifier)
                .then(if (scrollable) Modifier.verticalScroll(scrollState) else Modifier),
        ) {
            Spacer(Modifier.height(topInset + barHeight))
            if (largeTitle != null) {
                // The title drifts diagonally as the page is pulled: down, and from the leading
                // edge toward the centre. The vertical half of the diagonal is PADDING, not a
                // translation, so everything under it moves with it.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            top = 18.dp + 30.dp * travel,
                            bottom = 22.dp + 30.dp * travel,
                        )
                ) {
                    Text(
                        largeTitle,
                        color = Ios.Label,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(BiasAlignment(-1f + travel, 0f)),
                    )
                }
            }
            content()
            Spacer(Modifier.height(bottomInset))
        }

        if (hasBar) {
            Box(modifier = Modifier.fillMaxWidth().height(topInset + 44.dp).padding(top = topInset)) {
                if (onBack != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .clickable(onClick = onBack)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = Ios.Label,
                            modifier = Modifier
                                .size(22.dp)
                                // Points back the way you came, which is rightward in Persian.
                                .scale(
                                    scaleX = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f,
                                    scaleY = 1f,
                                ),
                        )
                        if (backLabel != null) {
                            Text(backLabel, color = Ios.Label, fontSize = 16.sp)
                        }
                    }
                }
                if (title != null) {
                    Text(
                        title,
                        color = Ios.Label,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 88.dp),
                    )
                }
                if (trailing != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(horizontal = 12.dp),
                    ) {
                        trailing()
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the action sheet

/** iOS's action sheet: a titled card of actions and a separate Cancel, over a dimmed screen. */
@Composable
fun ActionSheet(title: String, onDismiss: () -> Unit, content: @Composable SettingsGroupScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                title, color = Ios.SecondaryLabel, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ios.DialogSurface)) {
                SettingsGroup(horizontal = 0.dp, content = content)
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ios.DialogSurface)
                    .clickable(onClick = onDismiss).padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(tr("انصراف", "Cancel"), color = Ios.Blue, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}
