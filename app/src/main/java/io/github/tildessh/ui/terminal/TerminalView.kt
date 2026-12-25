package io.github.tildessh.ui.terminal

import android.content.ClipboardManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.terminal.ScreenSnapshot
import io.github.tildessh.core.terminal.text
import io.github.tildessh.session.SessionInfo
import io.github.tildessh.session.SessionStatus
import io.github.tildessh.ui.LocalSnackbar
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Padding = 8.dp

/** Longer than a frame, so opening the keyboard resizes the terminal once, at the end. */
private const val RESIZE_DELAY_MS = 100L

private const val SPEECH_INTERVAL_MS = 250L

/** [onArrows] scrolls a full-screen program, up if positive. [inputs] emits when the user sends something. */
@Composable
internal fun TerminalView(
    screens: StateFlow<ScreenSnapshot>,
    createState: (ScreenSnapshot, Int) -> TerminalViewState,
    session: SessionInfo,
    inputs: Flow<Unit>,
    locked: Boolean,
    fontSizeSp: Int,
    onFontSize: (Int) -> Unit,
    onResize: (PtySize) -> Unit,
    onArrows: (Int) -> Unit,
    onPaste: (String) -> Unit,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val handleHeight = with(density) { (HandleRadius * 2).toPx() }
    val padding = with(density) { Padding.roundToPx() }
    val latestCreateState by rememberUpdatedState(createState)
    val state = remember(screens, padding) { latestCreateState(screens.value, padding) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) { screens.flowWithLifecycle(lifecycle).collect { state.show(it) } }

    var pinchedSp by remember { mutableStateOf<Int?>(null) }
    var pinching by remember { mutableStateOf(false) }
    LaunchedEffect(fontSizeSp) { pinchedSp = null }
    val shownSp = pinchedSp ?: fontSizeSp
    val fontSize = with(density) { shownSp.sp.toPx() }
    val boldText = LocalConfiguration.current.fontWeightAdjustment
    val renderer = remember(fontSize, boldText) { CellRenderer(fontSize, boldText) }
    SideEffect { state.cell = renderer.cell }

    val latestShownSp by rememberUpdatedState(shownSp)
    val latestOnFontSize by rememberUpdatedState(onFontSize)
    val latestOnResize by rememberUpdatedState(onResize)
    val latestOnArrows by rememberUpdatedState(onArrows)
    val latestOnPaste by rememberUpdatedState(onPaste)
    val latestOnTap by rememberUpdatedState(onTap)

    LaunchedEffect(state) {
        // At once the first time, since the shell opens with this size.
        var measured = false
        snapshotFlow { state.grid.takeUnless { pinching } }.filterNotNull().collectLatest {
            if (measured) delay(RESIZE_DELAY_MS)
            latestOnResize(it)
            measured = true
        }
    }

    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val toolbar = LocalTextToolbar.current
    val scope = rememberCoroutineScope()
    val platformClipboard = LocalClipboard.current
    val clipboard = remember(platformClipboard) { TerminalClipboard(platformClipboard) }
    val canPaste = session.status == SessionStatus.CONNECTED && !locked
    val latestCanPaste by rememberUpdatedState(canPaste)
    // Only the clip's type, since reading the text makes Android show a notice.
    val clipboardHasText = {
        context.getSystemService(ClipboardManager::class.java).primaryClipDescription?.hasMimeType("text/*") == true
    }
    val snackbar = LocalSnackbar.current
    val tooLong = stringResource(R.string.terminal_copy_too_long)
    val copy = { text: String -> scope.launch { if (!clipboard.copy(text)) snackbar.showSnackbar(tooLong) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var touching by remember { mutableStateOf(false) }
    var dragPoint by remember { mutableStateOf<Offset?>(null) }
    val clearSelection = {
        toolbar.hide()
        dragPoint = null
        state.clearSelection()
    }
    val paste: () -> Unit = {
        clearSelection()
        scope.launch { clipboard.text()?.let { latestOnPaste(it) } }
    }
    val copySelection: () -> Unit = {
        copy(state.selectedText())
        clearSelection()
    }
    val tap = { if (state.selection != null) clearSelection() else latestOnTap() }

    LaunchedEffect(state, locked) { if (locked) clearSelection() }
    LaunchedEffect(state, inputs) { inputs.collect { clearSelection() } }
    DisposableEffect(canPaste) { onDispose { toolbar.hide() } }

    // Positive is toward the newest output, as screen readers expect. The state counts a finger's pixels, the other
    // way.
    val scrolling = remember(state) {
        ScrollableState { forward ->
            when {
                state.dragIsStale -> forward
                state.scrollsWithKeys -> {
                    state.dragKeys(-forward).let { if (it != 0) latestOnArrows(it) }
                    forward
                }
                else -> -state.scrollBy(-forward)
            }
        }
    }
    val fling = ScrollableDefaults.flingBehavior()
    val flingUnlessKeys = remember(state, fling) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                if (state.takeStaleFling() || state.scrollsWithKeys) return 0f
                val scroll = this
                // Stops where a program takes the screen, or it would get the rest as arrow keys.
                val untilKeys = object : ScrollScope {
                    override fun scrollBy(pixels: Float) = if (state.scrollsWithKeys) 0f else scroll.scrollBy(pixels)
                }
                return with(fling) { untilKeys.performFling(initialVelocity) }
            }
        }
    }
    val overscroll = rememberOverscrollEffect()

    LaunchedEffect(state, canPaste) {
        snapshotFlow {
            if (touching || dragPoint != null || scrolling.isScrollInProgress) null else state.selectionBounds()
        }.collect { bounds ->
            if (bounds != null) {
                // Below the handles when it doesn't fit above the selection.
                val clear = bounds.copy(bottom = bounds.bottom + handleHeight)
                toolbar.showMenu(clear.translate(origin), copySelection, paste.takeIf { latestCanPaste && clipboardHasText() }, null, null)
            } else if (state.selection != null) {
                toolbar.hide()
            }
        }
    }

    val copyScreenLabel = stringResource(R.string.terminal_copy_screen)
    val copyAllLabel = stringResource(R.string.terminal_copy_all)
    val pasteLabel = stringResource(R.string.action_paste)
    val actions = if (locked) emptyList() else listOfNotNull(
        CustomAccessibilityAction(copyScreenLabel) {
            copy(state.screen.text(state.shownRows))
            true
        },
        CustomAccessibilityAction(copyAllLabel) {
            copy(state.screen.text())
            true
        },
        CustomAccessibilityAction(pasteLabel) {
            paste()
            true
        }.takeIf { canPaste },
    )
    val description = stringResource(R.string.terminal_output_description, session.host.label)
    val speaking = isAccessibilityOn() && !locked
    val spoken by produceState<SpokenScreen?>(null, state, speaking) {
        value = null
        if (!speaking) return@produceState
        // Only the latest after each pause, so fast output can't flood a screen reader.
        snapshotFlow { SpokenScreen(state.screen, state.top, state.shownRows, state.cell) }.collect {
            value = it
            delay(SPEECH_INTERVAL_MS)
        }
    }

    val colors = MaterialTheme.colorScheme
    val selectionColors = LocalTextSelectionColors.current
    val palette = remember(colors, selectionColors) { TerminalPalette(colors, selectionColors) }
    val touchRadius = with(density) { 24.dp.toPx() }

    Box(
        modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touching = true
                    toolbar.hide()
                    state.startDrag()
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        touching = false
                        state.endDrag()
                    }
                }
            },
        // The handles are placed from the left, in right-to-left languages too.
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { state.size = it }
                .semantics {
                    contentDescription = description
                    onClick {
                        tap()
                        true
                    }
                    customActions = actions
                    spoken?.let { shown ->
                        verticalScrollAxisRange = ScrollAxisRange({ shown.scrolled }, { shown.scrollable })
                    }
                }
                .magnifier(sourceCenter = { dragPoint ?: Offset.Unspecified })
                .overscroll(overscroll)
                .scrollable(scrolling, Orientation.Vertical, overscroll, reverseDirection = true, flingBehavior = flingUnlessKeys)
                .pointerInput(state) { detectTapGestures { tap() } }
                .pointerInput(state, locked) {
                    if (locked) return@pointerInput
                    var at = Offset.Zero
                    detectDragGesturesAfterLongPress(
                        onDragStart = { start ->
                            at = start
                            if (state.selectAt(start)) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dragPoint = start
                            } else if (state.selection == null && latestCanPaste && clipboardHasText()) {
                                // On empty space. Selected text brings its own toolbar.
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                toolbar.showMenu(Rect(origin + start, touchRadius), null, paste, null, null)
                            }
                        },
                        onDragEnd = { dragPoint = null },
                        onDragCancel = { dragPoint = null },
                    ) { change, moved ->
                        change.consume()
                        at += moved
                        if (dragPoint != null) {
                            dragPoint = at
                            if (state.extendTo(at)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
                .pointerInput(state, locked) {
                    if (locked) return@pointerInput
                    var size = 0f
                    detectPinch(
                        canStart = { state.selection == null },
                        onStart = {
                            size = latestShownSp.toFloat()
                            pinching = true
                        },
                        onZoom = {
                            size = zoomedFontSize(size, it)
                            pinchedSp = size.roundToInt()
                        },
                        onEnd = {
                            pinching = false
                            pinchedSp?.let { latestOnFontSize(it) }
                        },
                    )
                }
                .drawBehind {
                    drawIntoCanvas { renderer.draw(it.nativeCanvas, state, palette, showCursor = session.isActive) }
                },
        ) {
            spoken?.let { SpokenRows(it, actions, tap) }
        }
        if (!locked) {
            SelectionHandle(state, start = true, selectionColors.handleColor, onDrag = { dragPoint = it })
            SelectionHandle(state, start = false, selectionColors.handleColor, onDrag = { dragPoint = it })
        }
    }
}

private data class SpokenScreen(val screen: ScreenSnapshot, val top: ScrollPosition, val rows: LongRange, val cell: CellSize) {
    /** In pixels. */
    val scrolled get() = (rows.first - screen.firstRow) * cell.height.toFloat()
    val scrollable get() = maxOf(scrolled, (screen.lastRow - rows.last + rows.first - screen.firstRow) * cell.height.toFloat())
}

/** Invisible boxes over the rows, for screen readers. */
@Composable
private fun SpokenRows(shown: SpokenScreen, actions: List<CustomAccessibilityAction>, onTap: () -> Unit) {
    val height = with(LocalDensity.current) { shown.cell.height.toDp() }
    val padding = with(LocalDensity.current) { Padding.roundToPx() }
    for (number in shown.rows) {
        val words = spokenText(shown.screen.row(number), shown.screen.cols) ?: continue
        key(number) {
            Box(
                Modifier
                    .offset {
                        val y = padding + (number - shown.top.row).toInt() * shown.cell.height - shown.top.offset.roundToInt()
                        IntOffset(0, y)
                    }
                    .fillMaxWidth()
                    .height(height)
                    .semantics(mergeDescendants = true) {
                        text = AnnotatedString(words)
                        onClick {
                            onTap()
                            true
                        }
                        customActions = actions
                    },
            )
        }
    }
}

@Composable
private fun isAccessibilityOn(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var on by remember(manager) { mutableStateOf(manager.isEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.AccessibilityStateChangeListener { on = it }
        manager.addAccessibilityStateChangeListener(listener)
        on = manager.isEnabled // it may have changed before the listener was there
        onDispose { manager.removeAccessibilityStateChangeListener(listener) }
    }
    return on
}
