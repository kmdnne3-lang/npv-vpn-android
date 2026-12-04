package com.mlmvpn.lite

import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mlmvpn.lite.ui.LocalContentTopInset
import com.mlmvpn.lite.ui.LocalSystemBottomPadding
import com.mlmvpn.lite.ui.LocalSystemTopPadding
import com.mlmvpn.lite.ui.LocalWindowSizePx
import com.mlmvpn.lite.npv.NpvEngine
import com.mlmvpn.lite.ui.npv.NpvScreen

// ---- brand palette (v2: deep violet midnight + aurora, electric violet accent) ----
val Bg = Color(0xFF0C0A17)
val Surface2 = Color(0xFF161327)
val Surface3 = Color(0xFF1E1A33)
val Accent = Color(0xFF8B5CF6)
val Accent2 = Color(0xFF67E8F9)
val TextMain = Color(0xFFF1EEFF)
val TextSub = Color(0xFF9C93C4)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The tunnel can outlive the process: bring the "which config is selected" state back,
        // so the main page marks it again after a restart.
        NpvEngine.restoreCurrentId(this)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MlmTheme { NpvRoot() }
            }
        }
    }
}

@Composable
fun MlmTheme(content: @Composable () -> Unit) {
    androidx.compose.material3.MaterialTheme(
        colorScheme = androidx.compose.material3.darkColorScheme(
            primary = Accent,
            background = Bg,
            surface = Surface2,
            onBackground = TextMain,
            onSurface = TextMain,
            onSurfaceVariant = TextSub,
        ),
        content = content,
    )
}

/**
 * The whole app is the «NPV» section: the screen runs edge to edge on the violet aurora, and the
 * insets + measured window size it publishes here are what the glass and the floating bars use.
 */
@Composable
private fun NpvRoot() {
    val view = LocalView.current
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnGlobalLayoutListener { sizePx = IntSize(view.width, view.height) }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    val insets = WindowInsets.systemBars.asPaddingValues()
    CompositionLocalProvider(
        LocalWindowSizePx provides sizePx,
        LocalSystemTopPadding provides insets.calculateTopPadding(),
        LocalSystemBottomPadding provides insets.calculateBottomPadding(),
        LocalContentTopInset provides insets.calculateTopPadding(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF131028), Bg, Color(0xFF080610)))
                )
        ) {
            // The aurora: two soft light pools, violet up top and cyan low, that give the
            // glass something to catch instead of floating on flat black.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF7C3AED).copy(alpha = 0.20f), Color.Transparent),
                        center = Offset(sizePx.width * 0.85f, sizePx.height * 0.08f),
                        radius = if (sizePx.width > 0) sizePx.width * 1.1f else 1400f,
                    )
                )
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF22D3EE).copy(alpha = 0.12f), Color.Transparent),
                        center = Offset(sizePx.width * 0.1f, sizePx.height * 0.95f),
                        radius = if (sizePx.width > 0) sizePx.width * 1.2f else 1600f,
                    )
                )
            )
            // No top padding here: IosScreen clears the status bar itself, so the glass runs
            // under it and the content fades out on its way up.
            NpvScreen()
        }
    }
}
