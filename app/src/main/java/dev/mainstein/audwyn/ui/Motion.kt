package dev.mainstein.audwyn.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.CancellationException

/** False for a page that is on its way out: its back handler doesn't answer for the page coming in, and its tones stop. */
val LocalPageActive = compositionLocalOf { true }

/** Content of a page switch, told whether it is the page to stay. */
@Composable
fun AnimatedContentScope.Page(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPageActive provides (LocalPageActive.current && transition.targetState == EnterExitState.Visible), content = content)

/**
 * [start] when the app is on screen and [on], [stop] as soon as either ends, so that a test tone doesn't go on behind
 * another app or a dark screen. Not by state: nothing is recomposed while the app is away.
 */
@Composable
fun WhileOnScreen(on: Boolean, start: () -> Unit, stop: () -> Unit) = LifecycleStartEffect(on) {
    if (on) start()
    onStopOrDispose { if (on) stop() }
}

/** Quick at first and then a long settle, for what comes in or moves. */
private val Settle = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

private fun part(percent: Int): (Int) -> Int = { it * percent / 100 }

// The old content is nearly gone before the new one shows: two texts are never read through each other.
private fun arrive(millis: Int) = fadeIn(tween(millis * 65 / 100, millis * 3 / 10, LinearOutSlowInEasing))
private fun leave(millis: Int) = fadeOut(tween(millis * 35 / 100, easing = LinearEasing))
private fun resize(millis: Int) = SizeTransform(clip = false) { _, _ -> tween(millis, easing = Settle) }

/** Into a page from the right, back out to the right. */
fun pageMotion(opening: Boolean): ContentTransform {
    val d = if (opening) 8 else -8
    return (slideInHorizontally(tween(PAGE, easing = Settle), part(d)) + arrive(PAGE)) togetherWith
        (slideOutHorizontally(tween(PAGE, easing = Settle), part(-d)) + leave(PAGE))
}

/** Between neighbours, tabs or sections: a small step in the direction of the one chosen. */
fun AnimatedContentTransitionScope<*>.sideMotion(forward: Boolean, percent: Int, millis: Int): ContentTransform {
    val d = if (forward) percent else -percent
    return (slideInHorizontally(tween(millis, easing = Settle), part(d)) + arrive(millis)) togetherWith
        (slideOutHorizontally(tween(millis, easing = Settle), part(-d)) + leave(millis)) using resize(millis)
}

/** One thing in the place of another. */
fun AnimatedContentTransitionScope<*>.swapMotion(millis: Int = 180): ContentTransform = arrive(millis) togetherWith leave(millis) using resize(millis)

private const val PAGE = 240

/** How far the gesture alone gets through [pullMotion]; the rest is the page leaving once the finger lets go. */
private const val PULL = 0.5f
/** How much of the width the page has moved by then. */
private const val PULL_WIDTH = 0.08f

/** The page follows the finger during a back gesture and uncovers the one below. Let go, it slides off, never see-through. */
private fun pullMotion(): ContentTransform = ContentTransform(
    fadeIn(tween(PAGE, easing = LinearEasing), 0.6f),
    scaleOut(tween(PAGE, easing = { (it / PULL).coerceAtMost(1f) }), 0.92f) +
        slideOutHorizontally(tween(PAGE, easing = { if (it < PULL) it / PULL * PULL_WIDTH else PULL_WIDTH + (it - PULL) / (1f - PULL) * (1f - PULL_WIDTH) })) { it },
    targetContentZIndex = -1f, sizeTransform = null,
)

/**
 * A list (null) and the pages opened from it. Leaving with the back gesture can be watched and taken back: the page
 * follows the finger (Android 14 and later; older ones just go back).
 */
@Composable
fun <T : Any> PageHost(open: T?, onClose: () -> Unit, label: String, content: @Composable (T?) -> Unit) {
    val p = LocalPalette.current
    val seek = remember { SeekableTransitionState(open) }
    val pages = rememberTransition(seek, label)
    var pull by remember { mutableFloatStateOf(0f) }
    // The finger is down; and whether the page now leaving was pulled, which lasts until it is gone.
    var pulling by remember { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(false) }
    PredictiveBackHandler(open != null && LocalPageActive.current) { events ->
        try {
            events.collect { pull = it.progress; pulled = true; pulling = true }
            onClose()
        } catch (_: CancellationException) {
            // Taken back: the page returns to its place below.
        } finally { pulling = false }
    }
    if (pulling) LaunchedEffect(pull) { seek.seekTo((pull * PULL).coerceIn(0f, 1f), null) }
    else LaunchedEffect(open) {
        if (seek.currentState != open) seek.animateTo(open, if (pulled) tween(260, easing = Settle) else null)
        else if (seek.targetState != open) {
            // The same way back as it came. One step a frame, each done before the next, and settled on the page only then.
            val way = TargetBasedAnimation(tween(160, easing = Settle), Float.VectorConverter, seek.fraction, 0f)
            val start = withFrameNanos { it }
            do {
                val time = withFrameNanos { it } - start
                seek.seekTo(way.getValueFromNanos(time).coerceIn(0f, 1f))
            } while (!way.isFinishedFromNanos(time))
            seek.snapTo(open)
        }
        pulled = false
    }
    pages.AnimatedContent(transitionSpec = { if (pulled && targetState == null) pullMotion() else pageMotion(targetState != null) }) { page ->
        val held = pulled && page != null
        val shape = RoundedCornerShape(if (held) 28.dp else 0.dp)
        Box(Modifier.fillMaxSize().clip(shape).background(p.bg).then(if (held) Modifier.border(1.dp, p.line, shape) else Modifier)) { Page { content(page) } }
    }
}

/** Unfolds [content] below what opened it. */
@Composable
fun Expand(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible, modifier,
        enter = expandVertically(spring(0.88f, 450f)) + fadeIn(tween(170, 40)),
        exit = shrinkVertically(tween(190, easing = Settle)) + fadeOut(tween(90)),
    ) { Column { content() } }
}

/** Gives a little under the finger. [source] is the one its clickable reports to. */
@Composable
fun Modifier.pressScale(source: InteractionSource, enabled: Boolean = true): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed && enabled) 0.975f else 1f, spring(0.75f, 650f), label = "press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** [fraction], growing from nothing the first time and gliding to every new value after. Coming back to the page doesn't start it over. */
@Composable
fun grow(fraction: Float): State<Float> {
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    return animateFloatAsState(if (shown) fraction else 0f, spring(0.85f, 380f), label = "grow")
}

/** 1 while [on], gliding to 0 and back: how much of something moving is there. */
@Composable
fun presence(on: Boolean): State<Float> = animateFloatAsState(if (on) 1f else 0f, tween(220), label = "presence")

/** Whether anything of it is still there, so its movement can run until it has faded. */
@Composable
fun State<Float>.lingers(): Boolean = remember(this) { derivedStateOf { value > 0f } }.value

/** 0 to 1 over and over. Only for something that is happening right now: it keeps the screen drawing. */
@Composable
fun loop(millis: Int): State<Float> =
    rememberInfiniteTransition(label = "loop").animateFloat(0f, 1f, infiniteRepeatable(tween(millis, easing = LinearEasing)), label = "loop")

/** Between [from] and 1, back and forth, while something is happening. */
@Composable
fun pulse(from: Float, millis: Int): State<Float> =
    rememberInfiniteTransition(label = "pulse").animateFloat(from, 1f, infiniteRepeatable(tween(millis), RepeatMode.Reverse), label = "pulse")

/** [value], or the last one there was: what fades out keeps saying what it said. */
@Composable
fun <T : Any> lastOf(value: T?, first: T): T {
    val last = remember { arrayOf<Any>(first) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T
}

/** Digits of equal width, so a running number doesn't shake. */
@Composable
fun tabular(): TextStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
