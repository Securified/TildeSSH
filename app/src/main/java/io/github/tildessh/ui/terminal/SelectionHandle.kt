package io.github.tildessh.ui.terminal

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val HandleTouch = 48.dp
internal val HandleRadius = 11.dp

/** [onDrag] gets the point it is dragged to, in the view's pixels, and null once it is let go. */
@Composable
internal fun SelectionHandle(state: TerminalViewState, start: Boolean, color: Color, onDrag: (Offset?) -> Unit) {
    val shown by remember(state, start) { derivedStateOf { state.handleTip(start) != null } }
    if (!shown) return
    val haptics = LocalHapticFeedback.current
    val latestOnDrag by rememberUpdatedState(onDrag)
    // A drag that takes the handle out of sight ends here.
    DisposableEffect(Unit) { onDispose { latestOnDrag(null) } }
    Box(
        Modifier
            .absoluteOffset { state.handleTip(start)?.let { touchArea(it, start, state.size.width) } ?: IntOffset.Zero }
            .size(HandleTouch)
            // At the screen's edge a drag would otherwise go back.
            .systemGestureExclusion()
            .pointerInput(state, start) {
                var at = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        // From the middle of the cell, so the row it points at is the one selected.
                        at = state.endCenter(start) ?: it
                        latestOnDrag(at)
                    },
                    onDragEnd = { latestOnDrag(null) },
                    onDragCancel = { latestOnDrag(null) },
                ) { change, moved ->
                    change.consume()
                    at += moved
                    latestOnDrag(at)
                    if (state.moveEnd(start, at)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
            .drawBehind {
                val tip = state.handleTip(start) ?: return@drawBehind
                val radius = HandleRadius.toPx()
                val area = touchArea(tip, start, state.size.width)
                val corner = Offset(tip.x - area.x - (if (start) radius else 0f), tip.y - area.y)
                drawRect(color, corner, Size(radius, radius))
                drawCircle(color, radius, Offset(tip.x - area.x + (if (start) -radius else radius), corner.y + radius))
            },
    )
}

private fun Density.touchArea(tip: Offset, start: Boolean, width: Int): IntOffset {
    val size = HandleTouch.roundToPx()
    val center = tip.x + (if (start) -HandleRadius.toPx() else HandleRadius.toPx())
    val left = (center - size / 2f).roundToInt().coerceIn(0, (width - size).coerceAtLeast(0))
    return IntOffset(left, tip.y.roundToInt())
}
