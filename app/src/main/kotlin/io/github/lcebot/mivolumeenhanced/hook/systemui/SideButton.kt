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
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import io.github.lcebot.mivolumeenhanced.hook.core.Res
import io.github.lcebot.mivolumeenhanced.hook.core.findByName
import io.github.lcebot.mivolumeenhanced.hook.core.guarded
import io.github.lcebot.mivolumeenhanced.hook.core.localized
import io.github.lcebot.mivolumeenhanced.hook.headset.AncMode

/**
 * Fades run linearly. An emphasized curve on the alpha reaches most of its change within the first
 * frames, so a fade on it reads as the view popping in or out.
 */
internal val FADE = LinearInterpolator()

/**
 * The ANC button beside the panel, for a panel state too tall for the row. It is the native
 * round button of the expanded panel, the same as silent and do-not-disturb there, with a blur of
 * its own in the volume dialog; behind Control Center's panel (dialog is false) everything is
 * blurred already. It is a child of the panel's full-screen [root], so it is drawn outside the
 * panel's bounds, and it follows the panel on every frame while shown: left of the expanded panel's
 * background, or left of the collapsed panel's buttons, level with do-not-disturb. While the panel is
 * collapsed, its window only takes touches where the plugin says, so [addTouchRegion] adds the button
 * to that.
 */
class SideButton(
    private val host: ViewGroup,
    private val dndRow: View,
    private val root: ViewGroup,
    dialog: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    private val context: Context = host.context
    private val button = RingerButton(host, floating = dialog)
    private val view = button.view
    private val blurFrame = root.findByName("blur_frame")
    private var observer: ViewTreeObserver? = null
    private val follower = ViewTreeObserver.OnPreDrawListener {
        guarded("button beside the panel not placed") { follow() }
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

    /** Where it stands, which differs from the base while it moves. */
    private var placedX = 0f
    private var placedY = 0f

    /**
     * 0 hidden, 1 in place, moving linearly in time. The alpha follows it as it is; the slide
     * follows it through [SLIDE], which played backwards is the accelerating exit, so one value
     * serves both directions and a reversal mid-way stays continuous.
     */
    private var fade = 0f
    private var animator: ValueAnimator? = null

    /**
     * The way from beside the collapsed panel to beside the expanded one, for a button that stands
     * beside both: 0 at [fromX] and [fromY], 1 in place.
     */
    private var moved = 1f
    private var fromX = 0f
    private var fromY = 0f
    private var move: ValueAnimator? = null

    /**
     * Set as the panel starts to expand. Its background fades in from nothing then, which must neither
     * take a button on screen down with it nor slow down one that fades in itself, see [frameAlpha].
     */
    private var aheadOfFrame = false

    /** The highest alpha of the background's fade so far, null until the fade has begun. */
    private var framePeak: Float? = null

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
        button.setExpanded(true)
    }

    fun setMode(mode: AncMode, tint: Int) = button.setMode(mode, tint)

    /**
     * [delayed] holds the fade back until the row that leaves the panel is nearly gone. The button
     * fades whenever the panel is on screen, also when the plan changes outside an expand or collapse,
     * so it never pops in. [expanded] tells which panel it stands beside.
     */
    fun show(expanded: Boolean, animate: Boolean, delayed: Boolean) {
        attach()
        if (animate && expanded) {
            aheadOfFrame = true
            framePeak = null
            if (shown && !besideFrame) moveFromHere()
        }
        besideFrame = expanded
        if (shown) return
        shown = true
        view.visibility = View.VISIBLE
        if (animate || root.isShown) {
            animateTo(1f, if (delayed) ENTER_DELAY_MS else 0L, ENTER_MS)
        } else {
            // A fade out can still be under way.
            animator?.cancel()
            setFade(1f)
        }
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

    private fun moveFromHere() {
        if (view.width == 0) return
        fromX = placedX
        fromY = placedY
        move?.cancel()
        moved = 0f
        move = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MOVE_MS
            interpolator = EMPHASIZED_DECELERATE
            addUpdateListener {
                moved = it.animatedValue as Float
                view.invalidate()
            }
            start()
        }
    }

    private fun gone() {
        animator?.cancel()
        move?.cancel()
        moved = 1f
        aheadOfFrame = false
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
                        if (!cancelled) guarded("button beside the panel not removed") { end() }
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
        placedX = fromX + (baseX - fromX) * moved
        placedY = fromY + (baseY - fromY) * moved
        view.translationX = placedX + Res.dp(context, SLIDE_DP) * (1f - SLIDE.getInterpolation(fade))
        view.translationY = placedY
        view.alpha = frameAlpha(frame) * fade
    }

    /**
     * What the button takes over of the background's alpha. While [aheadOfFrame] is set, that is only
     * what the background has lost since its peak, so the button keeps its own alpha as the background
     * fades in and still leaves with it if the panel is dismissed halfway.
     */
    private fun frameAlpha(frame: View?): Float {
        val alpha = frame?.alpha?.coerceIn(0f, 1f) ?: return 1f
        if (!aheadOfFrame) return alpha
        // The background of a panel that has not been expanded before is opaque until its fade begins.
        if (framePeak == null && alpha >= 1f) return 1f
        val peak = maxOf(framePeak ?: 0f, alpha)
        framePeak = peak
        if (peak >= 1f) aheadOfFrame = false
        return if (peak > 0f) alpha / peak else 1f
    }

    private val viewXY = IntArray(2)
    private val rootXY = IntArray(2)
    private val anchorXY = IntArray(2)
    private val dndXY = IntArray(2)

    private companion object {
        /** M3's emphasized decelerate, for the way from one panel to the other. */
        val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

        /**
         * Gentler than emphasized decelerate, which has the button in place while it is still mostly
         * transparent, so that the fade seems to go on alone. With this one both end together.
         */
        val SLIDE = DecelerateInterpolator()

        // The plugin's expand spring has settled after about 300ms, and what happens here ends with it:
        // the move, and the delay and the fade in together.
        const val MOVE_MS = 300L
        const val ENTER_DELAY_MS = 120L
        const val ENTER_MS = 180L
        const val EXIT_MS = 150L

        /** How far the button travels outwards while it fades in. */
        const val SLIDE_DP = 16f
    }
}
