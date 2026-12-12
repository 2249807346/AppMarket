package com.app.market.ui.navigation

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.nav.transition.NavGesture
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettlePhase
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavSwipeEdge
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.nav.transition.navDirectionalTransition
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition

private const val CommitDurationMillis = 450
private const val FadeDurationMillis = 160
private const val CancelStiffness = 1500f
private const val MaxScaleReduction = 0.15f
private val ExitDrift = 96.dp

private val BackGestureEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private val ExitFadeEasing = CubicBezierEasing(0.4f, 0f, 0.7f, 0.2f)

/** 前段极快、后段极缓的收尾曲线，对齐 .cache/Installer 的 CommitEasing。 */
private val CommitEasing: Easing = run {
    val knotX = 0.166666f
    val knotY = 0.4f
    val first = CubicBezierEasing(0.05f / knotX, 0f, 0.133333f / knotX, 0.06f / knotY)
    val second = CubicBezierEasing(
        (0.208333f - knotX) / (1f - knotX),
        (0.82f - knotY) / (1f - knotY),
        (0.25f - knotX) / (1f - knotX),
        (1f - knotY) / (1f - knotY),
    )
    Easing { fraction ->
        if (fraction < knotX) {
            knotY * first.transform(fraction / knotX)
        } else {
            knotY + (1f - knotY) * second.transform((fraction - knotX) / (1f - knotX))
        }
    }
}

/** 预测性返回时整页跟随手势缩放；普通 push/pop 仍用 Miuix 的滑入滑出。 */
internal fun appNavTransition(dismissDirection: NavSwipeDirection): NavTransition =
    navDirectionalTransition(
        push = NavTransitions.MiuixDefault,
        pop = NavTransitions.MiuixDefault,
        predictivePop = predictiveBackScaleTransition(dismissDirection),
    )

private fun predictiveBackScaleTransition(dismissDirection: NavSwipeDirection): NavTransition =
    navGraphicsTransition(
        dismissDirection = dismissDirection,
        motion = NavMotion(
            commit = NavSettleSpec.Tween(CommitDurationMillis, CommitEasing),
            cancel = NavSettleSpec.Spring(stiffness = CancelStiffness),
        ),
        scrim = { scope -> predictiveBackScrimFraction(scope) },
    ) { scope ->
        if (scope.relativeDepth <= 0f) {
            val progress = (-scope.relativeDepth).coerceIn(0f, 1f)
            val gesture = scope.gesture
            val settle = scope.settle
            val eased = BackGestureEasing.transform(progress)
            val scale = 1f - MaxScaleReduction * eased

            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(
                pivotX(gesture?.swipeEdge),
                pivotY(gesture, scope.layoutSize.height),
            )

            val phase = settle?.phase
            alpha = if (phase == NavSettlePhase.Commit) {
                1f - ExitFadeEasing.transform((settle.elapsedMillis / FadeDurationMillis).coerceIn(0f, 1f))
            } else {
                1f
            }
            translationX = if (phase == NavSettlePhase.Commit) {
                val fraction = (settle.elapsedMillis / CommitDurationMillis).coerceIn(0f, 1f)
                exitDirection(gesture?.swipeEdge) * with(scope.density) { ExitDrift.toPx() } *
                    CommitEasing.transform(fraction)
            } else {
                0f
            }
        }
    }

private fun predictiveBackScrimFraction(scope: NavTransitionScope): Float {
    val settle = scope.settle
    return if (settle?.phase == NavSettlePhase.Commit) {
        1f - CommitEasing.transform((settle.elapsedMillis / CommitDurationMillis).coerceIn(0f, 1f))
    } else {
        1f
    }
}

private fun pivotX(edge: NavSwipeEdge?): Float = when (edge) {
    NavSwipeEdge.Left -> 0.8f
    NavSwipeEdge.Right -> 0.2f
    else -> 0.5f
}

private fun pivotY(gesture: NavGesture?, height: Int): Float =
    if (gesture == null || height <= 0) 0.5f else (gesture.touchY / height).coerceIn(0.1f, 0.9f)

private fun exitDirection(edge: NavSwipeEdge?): Float = if (edge == NavSwipeEdge.Right) -1f else 1f
