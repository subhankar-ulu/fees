package com.example.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import com.example.model.UiState

/**
 * Shared motion tokens keeping transitions responsive (~150-240 ms), consistent,
 * and respectful of Android's system ANIMATOR_DURATION_SCALE (including 0f / disabled animations).
 */
object MotionTokens {
    const val DURATION_FAST_MS = 160
    const val DURATION_TAB_FADE_MS = 180
    const val DURATION_STANDARD_MS = 220

    val EaseStandard: Easing = FastOutSlowInEasing
    val EaseDecelerate: Easing = LinearOutSlowInEasing
    val EaseAccelerate: Easing = FastOutLinearInEasing

    fun readAnimatorDurationScale(context: Context): Float {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ).coerceAtLeast(0f)
        } catch (_: Throwable) {
            1f
        }
    }

    fun scaledDuration(baseMs: Int, scale: Float): Int {
        if (scale <= 0f) return 0
        return (baseMs * scale).toInt().coerceAtLeast(1)
    }

    fun <T> tweenOrSnap(
        durationMs: Int = DURATION_STANDARD_MS,
        scale: Float = 1f,
        easing: Easing = EaseStandard
    ): FiniteAnimationSpec<T> {
        val resolved = scaledDuration(durationMs, scale)
        return if (resolved <= 0) snap() else tween(durationMillis = resolved, easing = easing)
    }

    fun tabFadeEnter(scale: Float = 1f): EnterTransition {
        val d = scaledDuration(DURATION_TAB_FADE_MS, scale)
        return if (d <= 0) EnterTransition.None else fadeIn(tween(durationMillis = d, easing = EaseDecelerate))
    }

    fun tabFadeExit(scale: Float = 1f): ExitTransition {
        val d = scaledDuration(DURATION_TAB_FADE_MS, scale)
        return if (d <= 0) ExitTransition.None else fadeOut(tween(durationMillis = d, easing = EaseAccelerate))
    }

    fun inlineExpandEnter(scale: Float = 1f): EnterTransition {
        val d = scaledDuration(DURATION_FAST_MS, scale)
        return if (d <= 0) {
            EnterTransition.None
        } else {
            fadeIn(tween(durationMillis = d, easing = EaseDecelerate)) +
                expandVertically(
                    animationSpec = tween(durationMillis = d, easing = EaseStandard),
                    expandFrom = Alignment.Top
                )
        }
    }

    fun inlineShrinkExit(scale: Float = 1f): ExitTransition {
        val d = scaledDuration(DURATION_FAST_MS, scale)
        return if (d <= 0) {
            ExitTransition.None
        } else {
            fadeOut(tween(durationMillis = d, easing = EaseAccelerate)) +
                shrinkVertically(
                    animationSpec = tween(durationMillis = d, easing = EaseStandard),
                    shrinkTowards = Alignment.Top
                )
        }
    }

    fun directionalContentTransform(
        forward: Boolean,
        scale: Float = 1f
    ): ContentTransform {
        val enterMs = scaledDuration(DURATION_STANDARD_MS, scale)
        val exitMs = scaledDuration(DURATION_FAST_MS, scale)
        if (enterMs <= 0 || exitMs <= 0) {
            return EnterTransition.None togetherWith ExitTransition.None
        }
        val enter = slideInHorizontally(
            animationSpec = tween<IntOffset>(durationMillis = enterMs, easing = EaseStandard),
            initialOffsetX = { fullWidth ->
                val offset = (fullWidth / 8).coerceAtLeast(24)
                if (forward) offset else -offset
            }
        ) + fadeIn(tween(durationMillis = enterMs, easing = EaseDecelerate))

        val exit = slideOutHorizontally(
            animationSpec = tween<IntOffset>(durationMillis = exitMs, easing = EaseStandard),
            targetOffsetX = { fullWidth ->
                val offset = (fullWidth / 8).coerceAtLeast(24)
                if (forward) -offset else offset
            }
        ) + fadeOut(tween(durationMillis = exitMs, easing = EaseAccelerate))

        return enter togetherWith exit
    }
}

@Composable
fun rememberAnimatorDurationScale(): Float {
    val context = LocalContext.current
    return remember(context) {
        MotionTokens.readAnimatorDurationScale(context)
    }
}

/**
 * Coarse UI state category so live Firestore snapshot emissions within [CONTENT]
 * never trigger full-screen crossfades or replay entrance animations.
 */
enum class ContentStateBucket {
    LOADING,
    ERROR,
    EMPTY,
    CONTENT
}

fun contentStateBucketFor(vararg states: UiState<*>): ContentStateBucket {
    return when {
        states.any { it is UiState.Error } -> ContentStateBucket.ERROR
        states.any { it is UiState.Loading } -> ContentStateBucket.LOADING
        else -> ContentStateBucket.CONTENT
    }
}
