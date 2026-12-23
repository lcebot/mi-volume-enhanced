package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import io.github.lcebot.mivolumeenhanced.hook.core.findByName
import io.github.lcebot.mivolumeenhanced.hook.core.guarded
import kotlin.math.roundToInt

/**
 * Lets a panel on screen grow or shrink to its new size, which the plugin gives it at once. The layout
 * is the final one from the start. Until the animation has caught up, the parts of the panel are put on
 * their way right before each frame is drawn, so a layout in between cannot show through.
 *
 * The plugin's animations that place the same views, of the volume dialog as of Control Center's panel,
 * suppress the layout of the panel's root or of a view around it meanwhile. That tells that the panel is
 * theirs: none is resized here then, and one that is being resized is left to them as it is.
 */
class PanelResize(private val root: ViewGroup, panel: View) {
    /** [top] and [bottom] are where the view was put last, and [toTop] and [toBottom] where its layout is. */
    private class Part(val view: View) {
        val fromTop = view.top
        val fromBottom = view.bottom
        var top = fromTop
        var bottom = fromBottom
        var toTop = fromTop
        var toBottom = fromBottom

        /** Any other place than the one it was put in comes from a new layout. */
        fun readLayout() {
            if (view.top == top && view.bottom == bottom) return
            toTop = view.top
            toBottom = view.bottom
        }

        fun place(progress: Float) {
            top = between(fromTop, toTop, progress)
            bottom = between(fromBottom, toBottom, progress)
            view.setLeftTopRightBottom(view.left, top, view.right, bottom)
        }

        private fun between(from: Int, to: Int, progress: Float) = from + ((to - from) * progress).roundToInt()
    }

    /** The background of the expanded panel, the shadow, and the panel's content, all children of [root]. */
    private val views = listOfNotNull(root.findByName("blur_frame"), root.findByName("shadow"), panel)
    private var parts = emptyList<Part>()
    private var progress = 0f
    private var animator: ValueAnimator? = null

    /** Set at the end of [animator]. The last frame is still to be placed then, and may be the first one too. */
    private var ended = false

    /** To be run right after the new layout, null once it has. */
    private var laidOut: (() -> Unit)? = null
    private var observer: ViewTreeObserver? = null
    private val follower = ViewTreeObserver.OnPreDrawListener {
        guarded("panel size not animated") { placeParts() }
        true
    }

    /** Whether one of the plugin's animations has the panel. */
    fun isTaken(): Boolean = generateSequence<ViewParent>(root) { it.parent }.any { (it as? ViewGroup)?.isLayoutSuppressed == true }

    /**
     * Runs [resize], which has the panel laid out in its new size, and [delay]s the way there.
     * [laidOut] follows on the layout, before anything is drawn, with every view in its final place.
     */
    fun animate(delay: Long, resize: () -> Unit, laidOut: () -> Unit) {
        // Before an animation under way is ended, so that this one goes on from where it is.
        val from = views.filter { it.isShown && it.height > 0 }.map(::Part)
        finish()
        resize()
        parts = from
        progress = 0f
        ended = false
        this.laidOut = laidOut
        observer = root.viewTreeObserver.also { it.addOnPreDrawListener(follower) }
        val running = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay
            duration = RESIZE_MS
            interpolator = STANDARD
            addUpdateListener {
                progress = it.animatedValue as Float
                root.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator !== animation) return
                    // Without a window there is no frame to come.
                    if (!root.isAttachedToWindow) return stop()
                    ended = true
                    root.invalidate()
                }
            })
        }
        animator = running
        running.start()
    }

    /** Puts the panel where its layout is, at once. */
    fun finish() {
        val unfinished = parts
        stop()
        if (!isTaken()) unfinished.forEach {
            it.readLayout()
            it.place(1f)
        }
    }

    private fun stop() {
        val running = animator
        animator = null
        running?.cancel()
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(follower)
        observer = null
        laidOut = null
        parts = emptyList()
    }

    private fun placeParts() {
        if (isTaken()) return stop()
        laidOut?.let {
            laidOut = null
            it()
        }
        parts.forEach {
            it.readLayout()
            it.place(progress)
        }
        if (ended) stop()
    }

    private companion object {
        /** M3's standard easing. */
        val STANDARD = PathInterpolator(0.2f, 0f, 0f, 1f)
        const val RESIZE_MS = 250L
    }
}
