package io.github.tildessh.ui

import android.view.RoundedCorner
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.PathEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigationevent.NavigationEvent
import io.github.tildessh.ui.theme.isDark

// Values from the system's own animation, DefaultCrossActivityBackAnimation in WindowManager Shell.
private const val MIN_SCALE = 0.9f
private val EDGE_MARGIN = 8.dp
private val OPENING_OFFSET = 96.dp
private const val COMMIT_MILLIS = 450
private const val SCRIM_LIGHT = 0.2f
private const val SCRIM_DARK = 0.8f
private val GestureEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private val EmphasizedEasing = PathEasing(
    Path().apply {
        moveTo(0f, 0f)
        cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
        cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
    },
)

/** Holds the swipe's edge, which Navigation only passes to the predictive transitions. */
class BackSwipe(val nav: NavHostController) {
    var edge = NavigationEvent.EDGE_LEFT
}

/** Draws a back swipe's preview like the system's between activities. Other transitions are left alone. */
@Composable
fun AnimatedContentScope.BackPreview(entry: NavBackStackEntry, swipe: BackSwipe, content: @Composable () -> Unit) {
    // Read only to recompose on a pop. It can lag a frame, so the controller is asked for the actual top entry.
    val top by swipe.nav.currentBackStackEntryAsState()
    val onTop = top.let { swipe.nav.currentBackStackEntry?.id == entry.id }
    val closing = transition.targetState == EnterExitState.PostExit
    // During a swipe the closing screen is still on top and the opening one isn't yet.
    val previewing = if (closing) onTop else transition.currentState == EnterExitState.PreEnter && !onTop
    // Navigation seeks this with the swipe, so the linear value is the swipe's progress.
    val hidden by transition.animateFloat(
        transitionSpec = { tween(COMMIT_MILLIS, easing = LinearEasing) },
        label = "BackPreview",
    ) { if (it == EnterExitState.Visible) 0f else 1f }

    var role by remember { mutableStateOf<Boolean?>(null) } // true: closing screen, false: opening one
    var releasedAt by remember { mutableFloatStateOf(Float.NaN) }
    val commit = remember { Animatable(0f) }
    LaunchedEffect(previewing) {
        val wasClosing = role
        if (previewing) {
            role = closing
            releasedAt = Float.NaN
            commit.snapTo(0f)
        } else if (wasClosing != null) {
            val popped = wasClosing != (swipe.nav.currentBackStackEntry?.id == entry.id)
            if (popped) {
                releasedAt = if (wasClosing) hidden else 1f - hidden
                commit.animateTo(1f, tween(COMMIT_MILLIS, easing = LinearEasing))
            }
            role = null
        }
    }

    val scrim = if (MaterialTheme.colorScheme.isDark()) SCRIM_DARK else SCRIM_LIGHT
    val corner = LocalView.current.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
    val cornerShape = remember(corner) { if (corner > 0) RoundedCornerShape(corner.toFloat()) else null }
    Box(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                drawContent()
                if (role == false) drawRect(Color.Black, alpha = scrim * (1f - commit.value))
            }
            .graphicsLayer {
                val isClosing = role ?: return@graphicsLayer
                val shrunkLeft = (1f - MIN_SCALE) * size.width / 2
                val shrunkTop = (1f - MIN_SCALE) * size.height / 2
                val offset = OPENING_OFFSET.toPx()
                // A left-edge swipe moves the card toward the right edge; a right-edge one keeps it centred.
                val startLeft = if (isClosing) 0f else -offset
                val endLeft = when {
                    !isClosing -> -offset + shrunkLeft
                    swipe.edge == NavigationEvent.EDGE_RIGHT -> shrunkLeft
                    else -> 2 * shrunkLeft - EDGE_MARGIN.toPx()
                }
                val released = releasedAt
                val progress = if (released.isNaN()) (if (isClosing) hidden else 1f - hidden) else released
                val g = GestureEasing.transform(progress)
                var left = lerp(startLeft, endLeft, g)
                var y = lerp(0f, shrunkTop, g)
                var scale = lerp(1f, MIN_SCALE, g)
                if (!released.isNaN()) {
                    val e = EmphasizedEasing.transform(commit.value)
                    left = lerp(left, if (isClosing) left + offset else 0f, e)
                    y = lerp(y, 0f, e)
                    scale = lerp(scale, 1f, e)
                    if (isClosing) {
                        // Navigation removes the card when its playback ends, so a late release gets a shorter fade.
                        val fadeEnd = minOf(0.2f, 1f - released)
                        alpha = if (fadeEnd > 0f) (1f - (hidden - released) / fadeEnd).coerceIn(0f, 1f) else 0f
                    }
                }
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = left
                translationY = y
                scaleX = scale
                scaleY = scale
                cornerShape?.let {
                    shape = it
                    clip = true
                }
            },
    ) { content() }
}
