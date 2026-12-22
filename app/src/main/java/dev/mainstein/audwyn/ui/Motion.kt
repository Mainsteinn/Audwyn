package dev.mainstein.audwyn.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle

/** False for a page that is on its way out, so its back handler doesn't answer for the page coming in. */
val LocalPageActive = compositionLocalOf { true }

/** Content of a page switch, told whether it is the page to stay. */
@Composable
fun AnimatedContentScope.Page(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPageActive provides (LocalPageActive.current && transition.targetState == EnterExitState.Visible), content = content)

private fun part(percent: Int): (Int) -> Int = { it * percent / 100 }

/** Into a page from the right, back out to the right. */
fun pageMotion(opening: Boolean): ContentTransform =
    if (opening) (slideInHorizontally(tween(220), part(8)) + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(220), part(-4)) + fadeOut(tween(130)))
    else (slideInHorizontally(tween(200), part(-6)) + fadeIn(tween(200))) togetherWith (slideOutHorizontally(tween(200), part(8)) + fadeOut(tween(150)))

/** Between neighbours, tabs or sections: a small step in the direction of the one chosen. */
fun AnimatedContentTransitionScope<*>.sideMotion(forward: Boolean, percent: Int, millis: Int): ContentTransform {
    val d = if (forward) percent else -percent
    return (slideInHorizontally(tween(millis), part(d)) + fadeIn(tween(millis))) togetherWith
        (slideOutHorizontally(tween(millis), part(-d)) + fadeOut(tween(130))) using SizeTransform(clip = false) { _, _ -> tween(millis) }
}

/** One thing in the place of another. */
fun AnimatedContentTransitionScope<*>.swapMotion(millis: Int = 160): ContentTransform =
    fadeIn(tween(millis)) togetherWith fadeOut(tween(110)) using SizeTransform(clip = false) { _, _ -> tween(millis) }

/** Unfolds [content] below what opened it. */
@Composable
fun Expand(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible, modifier,
        enter = expandVertically(spring(0.88f, 450f)) + fadeIn(tween(150)),
        exit = shrinkVertically(tween(150)) + fadeOut(tween(110)),
    ) { Column { content() } }
}

/** Gives a little under the finger. [source] is the one its clickable reports to. */
@Composable
fun Modifier.pressScale(source: InteractionSource, enabled: Boolean = true): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed && enabled) 0.975f else 1f, spring(0.75f, 650f), label = "press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** [fraction], growing from nothing the first time and gliding to every new value after. */
@Composable
fun grow(fraction: Float): State<Float> {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    return animateFloatAsState(if (shown) fraction else 0f, spring(0.85f, 380f), label = "grow")
}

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
