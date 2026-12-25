package io.github.tildessh.ui.terminal

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tildessh.R
import io.github.tildessh.core.terminal.Sticky
import io.github.tildessh.core.terminal.TerminalKey
import io.github.tildessh.ui.AppIcons
import io.github.tildessh.ui.fadeEdges
import io.github.tildessh.ui.theme.IconSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Shorter than the usual 48 dp to leave more room for the terminal. */
private val RowHeight = 40.dp

/** Narrower keys are hard to hit. At just under 48 dp, a 360 dp phone fits seven whole keys. */
private val KeyMinWidth = 46.dp

private val LabelPadding = 8.dp

private val PinnedLineInset = 12.dp

/** How much of a key shows at the row's edge as a hint to swipe. */
private const val PEEK = 2f / 3

private val PadThreshold = 16.dp

private const val DISABLED_ALPHA = 0.38f

private const val REPEAT_DELAY_MS = 400L
private const val REPEAT_INTERVAL_MS = 60L

// Arrow pad repeat: PAD_SPEEDUP ms faster per pixel dragged beyond the threshold.
private const val PAD_SLOWEST_MS = 250L
private const val PAD_FASTEST_MS = 40L
private const val PAD_SPEEDUP = 2
private const val PAD_POLL_MS = 16L

/**
 * Snippets and the password can't wait for a session that isn't [connected], so their keys are off
 * until then. The password is the one saved for [hostLabel], whichever server is asking, so its key
 * names the host.
 */
@Composable
fun AccessoryBar(
    ctrl: Sticky,
    alt: Sticky,
    connected: Boolean,
    hostLabel: String,
    onKey: (TerminalKey) -> Unit,
    onCtrl: () -> Unit,
    onAlt: () -> Unit,
    onSnippets: () -> Unit,
    onPassword: () -> Unit,
) {
    val escLabel = stringResource(R.string.key_label_escape)
    val tabLabel = stringResource(R.string.key_label_tab)
    val ctrlLabel = stringResource(R.string.key_label_ctrl)
    val altLabel = stringResource(R.string.key_label_alt)
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val widestLabel = remember(measurer, style, escLabel, tabLabel, ctrlLabel, altLabel) {
        listOf(escLabel, tabLabel, ctrlLabel, altLabel).maxOf { measurer.measure(it, style).size.width }
    }
    val scroll = rememberScrollState()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight),
    ) {
        // Keeps the arrows in place in right-to-left languages.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            val swiped = listOf<@Composable () -> Unit>(
                { TextKey(escLabel, stringResource(R.string.key_escape)) { onKey(TerminalKey.ESCAPE) } },
                { TextKey(tabLabel, stringResource(R.string.key_tab)) { onKey(TerminalKey.TAB) } },
                { StickyKey(ctrlLabel, stringResource(R.string.key_ctrl), ctrl, onCtrl) },
                { StickyKey(altLabel, stringResource(R.string.key_alt), alt, onAlt) },
                { ArrowKey(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.key_left)) { onKey(TerminalKey.LEFT) } },
                { ArrowKey(Icons.Default.KeyboardArrowUp, stringResource(R.string.key_up)) { onKey(TerminalKey.UP) } },
                { ArrowKey(Icons.Default.KeyboardArrowDown, stringResource(R.string.key_down)) { onKey(TerminalKey.DOWN) } },
                { ArrowKey(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.key_right)) { onKey(TerminalKey.RIGHT) } },
                { ArrowPad(onKey) },
                { IconKey(AppIcons.Snippets, stringResource(R.string.snippets_title), enabled = connected, onSnippets) },
            )
            BoxWithConstraints {
                val width = with(LocalDensity.current) { keyWidth(constraints.maxWidth, swiped.size + 1, widestLabel).toDp() }
                val cell = Modifier.width(width).fillMaxHeight()
                Row {
                    Row(
                        Modifier
                            .weight(1f)
                            .fadeEdges(scroll)
                            // Off when everything fits, so a tap that slides a little still counts.
                            .horizontalScroll(scroll, enabled = scroll.maxValue > 0),
                    ) {
                        swiped.forEach { key -> Box(cell, propagateMinConstraints = true) { key() } }
                    }
                    val line = MaterialTheme.colorScheme.outlineVariant
                    Box(
                        cell.drawBehind {
                            if (scroll.maxValue > 0) {
                                val inset = PinnedLineInset.toPx()
                                drawLine(line, Offset(0f, inset), Offset(0f, size.height - inset), 1.dp.toPx())
                            }
                        },
                        propagateMinConstraints = true,
                    ) {
                        IconKey(AppIcons.Password, stringResource(R.string.key_password, hostLabel), enabled = connected, onPassword)
                    }
                }
            }
        }
    }
}

/** An equal share of [available] if the keys fit. Otherwise the row's edge cuts through a key, to show there are more. */
internal fun Density.keyWidth(available: Int, keys: Int, widestLabel: Int): Int {
    val min = maxOf(KeyMinWidth.roundToPx(), widestLabel + 2 * LabelPadding.roundToPx())
    if (keys * min <= available) return available / keys
    val whole = (available.toFloat() / min - PEEK).toInt().coerceAtLeast(1)
    return (available / (whole + PEEK)).toInt().coerceAtLeast(min)
}

/** The fill stops just short of the cell, so two locked keys don't run together. */
@Composable
private fun KeyCell(
    description: String,
    modifier: Modifier = Modifier,
    interactions: MutableInteractionSource = remember { MutableInteractionSource() },
    fill: Color = Color.Transparent,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .semantics { contentDescription = description }
            .padding(2.dp)
            .clip(MaterialTheme.shapes.small)
            .background(fill)
            .indication(interactions, LocalIndication.current),
        content = content,
    )
}

@Composable
private fun KeyLabel(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.clearAndSetSemantics { },
    )
}

@Composable
private fun KeyIcon(icon: ImageVector, enabled: Boolean = true) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Icon(
        icon,
        contentDescription = null,
        modifier = Modifier.size(IconSize.Small),
        tint = if (enabled) color else color.copy(alpha = DISABLED_ALPHA),
    )
}

/** Acts when a tap ends, so a swipe starting on it only scrolls the row. */
@Composable
private fun TapKey(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fill: Color = Color.Transparent,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    KeyCell(
        description = description,
        interactions = interactions,
        modifier = modifier
            // A mouse click would otherwise take focus, and a hardware keyboard with it, from the terminal.
            .focusProperties { canFocus = false }
            .clickable(interactions, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        fill = fill,
        content = content,
    )
}

@Composable
private fun TextKey(label: String, description: String, onClick: () -> Unit) {
    TapKey(description, onClick) { KeyLabel(label) }
}

@Composable
private fun IconKey(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    TapKey(description, onClick, enabled = enabled) { KeyIcon(icon, enabled) }
}

@Composable
private fun StickyKey(label: String, description: String, state: Sticky, onToggle: () -> Unit) {
    val stateText = stringResource(
        when (state) {
            Sticky.OFF -> R.string.key_state_off
            Sticky.ONCE -> R.string.key_state_once
            Sticky.LOCKED -> R.string.key_state_locked
        },
    )
    val accent = MaterialTheme.colorScheme.primary
    TapKey(
        description = description,
        onClick = onToggle,
        modifier = Modifier.semantics { stateDescription = stateText },
        fill = if (state == Sticky.LOCKED) accent else Color.Transparent,
    ) {
        KeyLabel(
            label,
            when (state) {
                Sticky.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
                Sticky.ONCE -> accent
                Sticky.LOCKED -> MaterialTheme.colorScheme.onPrimary
            },
        )
        if (state == Sticky.ONCE) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = LabelPadding)
                    .height(3.dp)
                    .background(accent, CircleShape),
            )
        }
    }
}

/** Sends when a tap ends, or repeats while held. Swiping the row or sliding off the key sends nothing more. */
@Composable
private fun ArrowKey(icon: ImageVector, description: String, onPress: () -> Unit) {
    val send by rememberUpdatedState(onPress)
    val interactions = remember { MutableInteractionSource() }
    KeyCell(
        description = description,
        interactions = interactions,
        modifier = Modifier
            .semantics {
                role = Role.Button
                onClick { send(); true }
            }
            .pointerInput(interactions) {
                detectTapGestures(
                    onPress = { position ->
                        val press = PressInteraction.Press(position)
                        interactions.emit(press)
                        var repeated = false
                        val released = coroutineScope {
                            val repeater = launch {
                                delay(REPEAT_DELAY_MS)
                                repeated = true
                                while (isActive) {
                                    send()
                                    delay(REPEAT_INTERVAL_MS)
                                }
                            }
                            tryAwaitRelease().also { repeater.cancel() }
                        }
                        if (released && !repeated) send()
                        interactions.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                    },
                )
            },
    ) { KeyIcon(icon) }
}

/** Repeats faster the further it is dragged. Takes the drag before the row can scroll. */
@Composable
private fun ArrowPad(onKey: (TerminalKey) -> Unit) {
    val scope = rememberCoroutineScope()
    val send by rememberUpdatedState(onKey)
    val threshold = with(LocalDensity.current) { PadThreshold.toPx() }
    val up = stringResource(R.string.key_up)
    val down = stringResource(R.string.key_down)
    val left = stringResource(R.string.key_left)
    val right = stringResource(R.string.key_right)

    KeyCell(
        description = stringResource(R.string.key_arrow_pad),
        modifier = Modifier
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(up) { send(TerminalKey.UP); true },
                    CustomAccessibilityAction(down) { send(TerminalKey.DOWN); true },
                    CustomAccessibilityAction(left) { send(TerminalKey.LEFT); true },
                    CustomAccessibilityAction(right) { send(TerminalKey.RIGHT); true },
                )
            }
            .pointerInput(threshold) {
                var offset = Offset.Zero
                var repeater: Job? = null
                detectDragGestures(
                    onDragStart = {
                        offset = Offset.Zero
                        repeater = scope.launch {
                            while (isActive) {
                                val o = offset
                                val distance = maxOf(abs(o.x), abs(o.y))
                                if (distance >= threshold) {
                                    send(
                                        if (abs(o.x) > abs(o.y)) {
                                            if (o.x > 0) TerminalKey.RIGHT else TerminalKey.LEFT
                                        } else {
                                            if (o.y > 0) TerminalKey.DOWN else TerminalKey.UP
                                        },
                                    )
                                    val pause = PAD_SLOWEST_MS - ((distance - threshold) * PAD_SPEEDUP).toLong()
                                    delay(pause.coerceIn(PAD_FASTEST_MS, PAD_SLOWEST_MS))
                                } else {
                                    delay(PAD_POLL_MS)
                                }
                            }
                        }
                    },
                    onDragEnd = { repeater?.cancel() },
                    onDragCancel = { repeater?.cancel() },
                    onDrag = { change, amount ->
                        change.consume()
                        offset += amount
                    },
                )
            },
    ) { KeyIcon(AppIcons.ArrowPad) }
}
