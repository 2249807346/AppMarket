package com.app.market.ui.navigation

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.nav.transition.NavGesture
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettlePhase
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavSwipeEdge
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import top.yukonga.miuix.kmp.nav.transition.navDirectionalTransition
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition

/** 预测性返回提交后的几何位移时长，对齐参考项目的 450ms 提交窗口。 */
private const val CommitDurationMillis = 450

/** 提交后的淡出时长，与几何位移解耦，页面在明显位移前就消失。 */
private const val FadeDurationMillis = 160

/** 主动返回（返回按钮 / 普通系统返回）的整页滑出时长，对齐参考项目 280ms。 */
private const val ReturnSlideDurationMillis = 280

private const val CancelStiffness = 1500f
private const val MaxScaleReduction = 0.15f
private val ExitDrift = 96.dp
private val PageShape = RoundedCornerShape(32.dp)

private val BackGestureEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private val ExitFadeEasing = CubicBezierEasing(0.4f, 0f, 0.7f, 0.2f)
private val ReturnSlideEasing = FastOutSlowInEasing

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

/**
 * 应用内统一的页面转场，对齐参考项目（.cache/Installer）的叠加页栈：
 *
 * - 普通 push：[pageSlideTransition]，新页从手势一侧整宽滑入；
 * - 普通 pop（返回按钮等）：[returnSlideTransition]，整页在 280ms 内滑出；
 * - 预测性返回：[predictiveBackScaleTransition]，页面以触点为中心缩放，提交后淡出并漂移。
 *
 * 三个分支共用同一条规则：**下层页面完全静止**（不位移、不缩放、不淡出），
 * 只由整屏遮罩负责压暗 / 揭开。这条规则让手势开始、取消与提交在分支切换时
 * 不发生几何跳变——Miuix 默认过渡的视差会让下层停在偏移位置，手势接管的瞬间
 * 下层会“跳”回原位，这正是要避免的观感。
 */
internal fun appNavTransition(dismissDirection: NavSwipeDirection): NavTransition =
    navDirectionalTransition(
        push = pageSlideTransition(),
        pop = returnSlideTransition(),
        predictivePop = predictiveBackScaleTransition(dismissDirection),
    )

/**
 * 普通 push：新页从手势一侧（LTR 右侧、RTL 左侧）整宽滑入，用时由程序化曲线控制；
 * 被覆盖层保持原位，只由遮罩从 0 渐进压暗，与参考项目的进入过程一致。
 */
private fun pageSlideTransition(): NavTransition = navGraphicsTransition { scope ->
    if (scope.relativeDepth <= 0f) {
        val progress = (-scope.relativeDepth).coerceIn(0f, 1f)
        val width = scope.layoutSize.width.toFloat()
        // 吸附到整像素：圆角页面的抗锯齿边缘在亚像素偏移下会闪烁出一条细线。
        translationX = (enterDirection(scope.layoutDirection) * progress * width).roundToInt().toFloat()
        shape = PageShape
        clip = progress > 0f
    }
    // 0 < d：被覆盖层完全静止，不做视差 / 淡出。
}

/**
 * 普通 pop：整页沿进入方向的反方向滑出，[ReturnSlideDurationMillis] 内走完全程，
 * 遮罩同步揭开。miuix 的程序化 pop 固定 500ms，视觉上比参考项目的主动返回拖沓。
 *
 * 时长用墙钟驱动（[NavSettle.elapsedMillis]）而不是深度：tween 的时长无法按
 * 场景定制。进度取“墙钟曲线”与“深度进度”的较大值，保证两者交接时单调、不倒退。
 */
private fun returnSlideTransition(): NavTransition = navGraphicsTransition(
    scrim = ::returnScrimFraction,
) { scope ->
    if (scope.relativeDepth <= 0f) {
        val progress = returnProgress(scope)
        val width = scope.layoutSize.width.toFloat()
        translationX = (enterDirection(scope.layoutDirection) * progress * width).roundToInt().toFloat()
        shape = PageShape
        clip = progress > 0f && progress < 1f
    }
}

/** 普通 pop 的离场进度：墙钟 280ms 主导，深度进度作为不倒退的下限。 */
private fun returnProgress(scope: NavTransitionScope): Float {
    val driven = (-scope.relativeDepth).coerceIn(0f, 1f)
    val settle = scope.settle?.takeIf { it.phase == NavSettlePhase.Programmatic } ?: return driven
    val fraction = (settle.elapsedMillis / ReturnSlideDurationMillis).coerceIn(0f, 1f)
    return maxOf(ReturnSlideEasing.transform(fraction), driven)
}

/** 普通 pop 的遮罩：随滑出同步在 280ms 内揭开到 0；静止状态仍按覆盖深度压暗。 */
private fun returnScrimFraction(scope: NavTransitionScope): Float {
    val covered = scope.relativeDepth.coerceIn(0f, 1f)
    val settle = scope.settle?.takeIf { it.phase == NavSettlePhase.Programmatic }
        ?: return covered
    val fraction = (settle.elapsedMillis / ReturnSlideDurationMillis).coerceIn(0f, 1f)
    // 取深度覆盖与墙钟剩余遮罩的较小值：被中断的 pop 重新计时时，遮罩不会先变暗再揭开。
    return minOf(covered, 1f - ReturnSlideEasing.transform(fraction))
}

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
            shape = PageShape
            clip = gesture != null || settle != null || progress > 0f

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

private fun enterDirection(layoutDirection: LayoutDirection): Float =
    if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
