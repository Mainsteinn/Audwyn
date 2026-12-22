package dev.mainstein.audwyn.ui

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** One row of a wheel; five of them show. */
internal val WHEEL_ROW = 42.dp
internal const val WHEEL_ROWS = 5
/** How far one row turns the drum, in degrees. */
private const val TURN = 21f
/** Rounds of a wheel without end. Nobody scrolls through half of them. */
private const val ROUNDS = 400

/** Which number a wheel stands on. An [endless] one starts over after its last number. */
@Stable
internal class WheelState(val count: Int, val endless: Boolean, val list: LazyListState) {
    private val row by derivedStateOf { list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset * 2 > size()) 1 else 0 }
    val value: Int get() = row % count

    private fun size() = list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: Int.MAX_VALUE

    /** Rolls to [target] the short way round. */
    suspend fun roll(target: Int) {
        val to = target.coerceIn(0, count - 1)
        if (!endless) return list.animateScrollToItem(to)
        val base = row - row % count + to
        val next = listOf(base - count, base, base + count).filter { it >= 0 }.minBy { abs(it - row) }
        list.animateScrollToItem(next)
    }

    suspend fun rollTo(row: Int) = list.animateScrollToItem(row)
}

@Composable
internal fun rememberWheel(count: Int, start: Int, endless: Boolean = false): WheelState {
    val list = rememberLazyListState(if (endless) count * (ROUNDS / 2) + start else start)
    return remember(count, endless, list) { WheelState(count, endless, list) }
}

/** Numbers on a drum that rolls under the finger and stops on one of them, with a tick for each that passes. */
@Composable
internal fun Wheel(state: WheelState, name: String, unit: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(state) {
        snapshotFlow { state.value }.distinctUntilChanged().drop(1).collect { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }
    // What the wheel doesn't use at its ends stays here: the page behind must not scroll along.
    val keep = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
            override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
        }
    }
    LazyColumn(
        modifier.height(WHEEL_ROW * WHEEL_ROWS).nestedScroll(keep).clearAndSetSemantics {
            contentDescription = name
            stateDescription = "${state.value} $unit"
            progressBarRangeInfo = ProgressBarRangeInfo(state.value.toFloat(), 0f..(state.count - 1).toFloat(), steps = (state.count - 2).coerceAtLeast(0))
            setProgress { v -> scope.launch { state.roll(v.roundToInt()) }; true }
        },
        state = state.list,
        contentPadding = PaddingValues(vertical = WHEEL_ROW * (WHEEL_ROWS / 2)),
        flingBehavior = rememberSnapFlingBehavior(state.list),
    ) {
        items(if (state.endless) state.count * ROUNDS else state.count) { i ->
            Box(
                Modifier.fillMaxWidth().height(WHEEL_ROW)
                    .pointerInput(i) { detectTapGestures { scope.launch { state.rollTo(i) } } }
                    .graphicsLayer {
                        // Rows from the middle: on a drum they tilt away, move closer together and get darker.
                        val at = state.list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i } ?: return@graphicsLayer
                        if (at.size == 0) return@graphicsLayer
                        val d = at.offset.toFloat() / at.size
                        val angle = (d * TURN).coerceIn(-89f, 89f)
                        val turn = Math.toRadians(TURN.toDouble()).toFloat()
                        translationY = (sin(d * turn) / turn - d) * at.size
                        rotationX = -angle
                        cameraDistance = 14f
                        alpha = (1f - abs(d) * 0.55f).coerceIn(0.12f, 1f)
                    },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text((i % state.count).toString(), Modifier.padding(end = 6.dp), fontSize = 25.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, style = tabular())
            }
        }
    }
}
