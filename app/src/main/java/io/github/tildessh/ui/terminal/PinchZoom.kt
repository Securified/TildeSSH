package io.github.tildessh.ui.terminal

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import io.github.tildessh.data.Settings
import kotlin.math.abs

/** Runs before the other touch handlers and consumes everything once the fingers pass the touch slop. */
internal suspend fun PointerInputScope.detectPinch(
    canStart: () -> Boolean,
    onStart: () -> Unit,
    onZoom: (Float) -> Unit,
    onEnd: () -> Unit,
) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    var pinching = false
    var unreported = 1f
    try {
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!pinching && event.changes.count { it.pressed } >= 2) {
                unreported *= event.calculateZoom()
                val moved = abs(1 - unreported) * event.calculateCentroidSize(useCurrent = false)
                if (moved > viewConfiguration.touchSlop && canStart()) {
                    pinching = true
                    onStart()
                }
            }
            if (pinching) {
                onZoom(event.calculateZoom())
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    } finally {
        if (pinching) onEnd()
    }
}

internal fun zoomedFontSize(sp: Float, zoom: Float): Float =
    (sp * zoom).coerceIn(Settings.FONT_SIZES.first.toFloat(), Settings.FONT_SIZES.last.toFloat())
