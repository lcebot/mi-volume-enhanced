package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import io.github.lcebot.mivolumeenhanced.hook.core.Res
import io.github.lcebot.mivolumeenhanced.hook.core.findByName
import io.github.lcebot.mivolumeenhanced.hook.core.localized
import io.github.lcebot.mivolumeenhanced.hook.headset.AncMode

/**
 * Fades run linearly. An emphasized curve on the alpha reaches most of its change within the first
 * frames, so a fade on it reads as the view popping in or out.
 */
internal val FADE = LinearInterpolator()

/**
 * The ANC button beside the panel, for a panel state too tall for the row. It is the native
 * round button of the expanded panel, the same as silent and do-not-disturb there. It is a
 * child of the panel's full-screen [root], so it is drawn outside the panel's bounds, and it follows
 * the panel on every frame while shown: left of the expanded panel's background, or left of the
 * collapsed panel's buttons, level with do-not-disturb. While the panel is collapsed, its window
 * only takes touches where the plugin says, so [addTouchRegion] adds the button to that.
 */
class SideButton(
    private val host: ViewGroup,
    private val dndRow: View,
    private val root: ViewGroup,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    private val context: Context = host.context
    private val button = RingerButton(host)
    private val view = button.view
    private val blurFrame = root.findByName("blur_frame")
    private var observer: ViewTreeObserver? = null
    private val follower = ViewTreeObserver.OnPreDrawListener {
        follow()
        true
    }

    /** Whether the button is meant to be on screen, including while it fades in. */
    private var shown = false

    /**
     * Whether the button stands beside the expanded panel's background or beside the collapsed
     * button column. Set while the button is shown and kept while it fades out, so a leaving
     * button does not jump from one to the other.
     */
    private var besideFrame = false

    /** Where [follow] last placed the button, kept for frames in which its anchor is gone. */
    private var baseX = 0f
    private var baseY = 0f

    /**
     * 0 hidden, 1 in place, moving linearly in time. The alpha follows it as it is; the slide
     * follows it through emphasized decelerate, which played backwards is the accelerating
     * exit, so one value serves both directions and a reversal mid-way stays continuous.
     */
    private var fade = 0f
    private var animator: ValueAnimator? = null

    init {
        button.timer.visibility = View.GONE
        button.blur.apply {
            setOnClickListener { onTap() }
            // The stacked row has a disconnect button; beside the panel there is room for only
            // one button, so disconnecting is its long press.
            setOnLongClickListener {
                onLongPress()
                true
            }
            contentDescription = context.localized("Noise control, long press to disconnect", "降噪控制，长按断开连接")
        }
        view.visibility = View.GONE
        root.addView(view, FrameLayout.LayoutParams(-2, -2))
        button.onExpanded(true, force = true)
    }

    /** Applies the current material even when the button's state did not change. */
    fun restyle(mode: AncMode, tint: Int) {
        update(mode, tint)
        button.applyMaterial()
    }

    fun update(mode: AncMode, tint: Int) = button.setMode(mode, tint)

    /**
     * [delayed] holds the fade back while the panel is still growing, so the button does not
     * appear beside a panel edge that is still moving. The button fades whenever the panel is
     * on screen, also when the plan changes outside an expand or collapse, so it never pops in.
     * [expanded] tells which panel it stands beside.
     */
    fun show(mode: AncMode, tint: Int, expanded: Boolean, animate: Boolean, delayed: Boolean) {
        update(mode, tint)
        attach()
        besideFrame = expanded
        if (shown) return
        shown = true
        view.visibility = View.VISIBLE
        if (animate || root.isShown) animateTo(1f, if (delayed) ENTER_DELAY_MS else 0L, ENTER_MS)
        else setFade(1f)
    }

    fun hide(animate: Boolean) {
        if (!shown) return
        shown = false
        if ((animate || root.isShown) && view.isAttachedToWindow) {
            animateTo(0f, 0L, EXIT_MS) { if (!shown) gone() }
        } else {
            gone()
        }
    }

    private fun gone() {
        animator?.cancel()
        setFade(0f)
        view.visibility = View.GONE
        detach()
    }

    fun release() {
        shown = false
        gone()
        root.removeView(view)
        button.release()
    }

    private fun animateTo(target: Float, delay: Long, duration: Long, end: (() -> Unit)? = null) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(fade, target).apply {
            startDelay = delay
            this.duration = duration
            interpolator = FADE
            addUpdateListener { setFade(it.animatedValue as Float) }
            if (end != null) {
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false

                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) end()
                    }
                })
            }
            start()
        }
    }

    /** The button is placed right before the frame is drawn, once the panel is where it will be. */
    private fun setFade(value: Float) {
        fade = value
        view.invalidate()
    }

    /** The system asks for this ahead of the drawing, so the button is placed for the frame first. */
    fun addTouchRegion(region: Region) {
        if (!shown || view.width == 0) return
        follow()
        view.getLocationInWindow(viewXY)
        region.union(Rect(viewXY[0], viewXY[1], viewXY[0] + view.width, viewXY[1] + view.height))
    }

    /** The window, and with it the observer, can change between shows; follow the current one. */
    private fun attach() {
        val current = root.viewTreeObserver
        if (observer !== current) {
            detach()
            // A view that is attached hands its listeners over to the window's observer, so the
            // follower can be on this one already.
            current.removeOnPreDrawListener(follower)
            current.addOnPreDrawListener(follower)
            observer = current
        }
    }

    private fun detach() {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(follower)
        observer = null
    }

    /** Places the button for the current frame. */
    fun follow() {
        if (view.visibility != View.VISIBLE || view.width == 0) return
        // Expanded, the panel's edge is its background, which the expand animation moves and
        // fades; collapsed, the background is hidden and the edge is the button column.
        val frame = blurFrame?.takeIf { besideFrame && it.visibility == View.VISIBLE }
        val anchor = if (besideFrame) frame else host
        if (anchor != null && anchor.isAttachedToWindow && host.visibility == View.VISIBLE) {
            root.getLocationInWindow(rootXY)
            anchor.getLocationInWindow(anchorXY)
            dndRow.getLocationInWindow(dndXY)
            baseX = (anchorXY[0] - rootXY[0] - Res.dp(context, 12f) - view.width).toFloat()
            baseY = dndXY[1] - rootXY[1] + (dndRow.height * dndRow.scaleY - view.height) / 2f
        }
        view.translationX = baseX + Res.dp(context, SLIDE_DP) * (1f - EMPHASIZED_DECELERATE.getInterpolation(fade))
        view.translationY = baseY
        view.alpha = (frame?.alpha ?: 1f) * fade
    }

    private val viewXY = IntArray(2)
    private val rootXY = IntArray(2)
    private val anchorXY = IntArray(2)
    private val dndXY = IntArray(2)

    private companion object {
        /** M3's emphasized decelerate, for the movement. */
        val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        const val EXIT_MS = 150L
        const val ENTER_MS = 300L

        /** About two thirds of the expand animation: the panel's edge has nearly arrived by then. */
        const val ENTER_DELAY_MS = 220L

        /** How far the button travels outwards while it fades in. */
        const val SLIDE_DP = 16f
    }
}
