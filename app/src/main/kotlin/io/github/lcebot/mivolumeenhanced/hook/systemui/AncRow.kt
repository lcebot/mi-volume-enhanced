package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.content.Context
import android.graphics.Region
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.FieldRef
import io.github.lcebot.mivolumeenhanced.hook.core.Generation
import io.github.lcebot.mivolumeenhanced.hook.core.HookLog
import io.github.lcebot.mivolumeenhanced.hook.core.HookOptions
import io.github.lcebot.mivolumeenhanced.hook.core.MethodRef
import io.github.lcebot.mivolumeenhanced.hook.core.Res
import io.github.lcebot.mivolumeenhanced.hook.core.findByName
import io.github.lcebot.mivolumeenhanced.hook.core.guarded
import io.github.lcebot.mivolumeenhanced.hook.core.localized
import io.github.lcebot.mivolumeenhanced.hook.core.requireByName
import io.github.lcebot.mivolumeenhanced.hook.headset.AncController
import io.github.lcebot.mivolumeenhanced.hook.headset.AncMode
import io.github.lcebot.mivolumeenhanced.hook.headset.AncState
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * The noise control row added to the volume panel, below the native silent and do-not-disturb rows.
 *
 * It is a [RingerButton] of the plugin. Expanded, the row's timer area holds a "disconnect" button: a
 * ringer button stretched to the timer bar's width, since it is an action and not a slider. In a
 * panel too tall for the row, a [SideButton] stands in for it.
 *
 * The native expand/collapse animator only knows two rows, so [syncFrame] copies the do-not-disturb
 * row's animated frame onto this row on every frame.
 */
class AncRow private constructor(
    val host: ViewGroup,
    private val buttonLayout: ViewGroup,
    private val dndRow: View,
    private val nativeDivider: View,
) {
    private val context: Context = host.context

    /**
     * The volume dialog (true) or Control Center's panel (false). Read on every use: the plugin
     * sets it after inflation, when the panel is attached to its controller.
     */
    val dialog: Boolean get() = NEED_SHOW_DIALOG.get(host) as? Boolean ?: true

    private val divider = View(context).apply { id = View.generateViewId() }
    private val button = RingerButton(host, buttonLayout)
    private val row = button.view
    private val timer = button.timer
    private val action = RingerButton(host)
    private val actionText = TextView(context)

    // The do-not-disturb row's parts whose animated bounds this row copies each frame.
    private val dndBlur = dndRow.findByName("bg_blur")
    private val dndStandard = dndRow.findByName("miui_standard_btn")
    private val dndIcon = dndRow.findByName("icon")
    private val dndTimer = dndRow.findByName("timer_layout")
    private val ringerRow = host.findByName("ringer_layout")
    private val ringerBlur = ringerRow?.findByName("bg_blur")

    private var side: SideButton? = null
    private var panelResize: PanelResize? = null
    private var state = AncState(available = false, mode = AncMode.OFF, next = AncMode.NOISE_CANCELLING)
    private var rendered = false
    private var fadingOut = false
    private var fadeIndex = -1
    private var fadeParams: ViewGroup.LayoutParams? = null
    private var expanded = false

    /** Whether the plugin shows its own buttons, as of the last update. It does not resize the panel for that. */
    private var hostShown = true

    /** The look the control was last styled for, null to have it styled again. */
    private var styled: Look? = null

    /** Whether the volume columns fill a page of four, which widens the panel and its timers. */
    private var fullPage = false
    private val controller = AncController.get(context)
    private val listener: (AncState) -> Unit = ::render
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = guarded("row not attached to the headset state") {
            controller.addListener(listener)
        }

        override fun onViewDetachedFromWindow(v: View) = guarded("row not detached from the headset state") {
            controller.removeListener(listener)
        }
    }

    /** One instance, so a panel that is not on screen queues it once, however often it is asked for. */
    private val resize = Runnable { guarded("panel not resized") { resizePanel(smooth = true) } }

    /** The plugin's show and hide animator this row has joined, and the view it was set up with. */
    private var animator: Any? = null
    private var volumeView: View? = null

    /** Injection order: a rebuilt panel's row is newer than the one it replaces. */
    private val serial = nextSerial++

    init {
        val source = nativeDivider.layoutParams
        divider.layoutParams = (source as? LinearLayout.LayoutParams)?.let { LinearLayout.LayoutParams(it) }
            ?: LinearLayout.LayoutParams(source)
        row.id = View.generateViewId()
        val at = buttonLayout.indexOfChild(dndRow) + 1
        buttonLayout.addView(divider, at)
        buttonLayout.addView(row, at + 1)
        // The plugin's layout gives the state layout around the rows a fixed height, which holds until
        // the plugin first applies a panel state; it has to grow.
        wrapHeight(host.findByName("miui_ringer_state_layout"))

        timer.removeAllViews()
        action.timer.visibility = View.GONE
        action.icon.visibility = View.GONE
        actionText.apply {
            gravity = Gravity.CENTER
            text = context.localized("Disconnect", "断开连接")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        action.standard.addView(actionText, ViewGroup.LayoutParams(-1, -1))
        timer.addView(action.view, FrameLayout.LayoutParams(actionWidth(), rowHeight()).apply { marginStart = actionMargin() })

        button.standard.accessibilityDelegate = null
        action.standard.accessibilityDelegate = null
        action.blur.contentDescription = context.localized("Disconnect the headset", "断开耳机连接")
        button.blur.setOnClickListener { tapped(::toggle) }
        action.blur.setOnClickListener { tapped(controller::disconnect) }

        row.tag = this
        row.visibility = View.GONE
        divider.visibility = View.GONE
        timer.visibility = View.GONE

        host.addOnAttachStateChangeListener(attachListener)
        if (host.isAttachedToWindow) {
            controller.addListener(listener)
        } else {
            // The plugin styles and lays out a new panel before attaching it, which is when this
            // row's listener is added and renders the state.
            state = controller.current()
        }
    }

    /** The plugin's own buttons give this feedback in the click listener that is replaced here. */
    private fun tapped(action: () -> Unit) {
        action()
        HAPTIC_FEEDBACK.invokeQuietly(host)
    }

    private fun toggle() = controller.toggle { mode ->
        if (HookOptions.current.island) ModeIsland.show(context.applicationContext ?: context, mode)
    }

    /** A placement change alters the plan without changing the headset state. */
    private fun onOptionsChanged() {
        update()
        refreshPanelSize()
    }

    // ---------------------------------------------------------------- hot reload

    /**
     * Takes everything of this row out of the panel, and returns what the row of the next copy of the
     * module needs to take its place, as [adopt] reads it. That holds nothing of this copy's own.
     */
    private fun release(): Array<Any?> {
        host.removeOnAttachStateChangeListener(attachListener)
        controller.removeListener(listener)
        host.removeCallbacks(resize)
        val standIn = leaveShowHideAnimator()
        side?.release()
        panelResize?.finish()
        finishFadeOut()
        row.animate().cancel()
        buttonLayout.removeView(row)
        buttonLayout.removeView(divider)
        // The plugin's animations can hold on to the row for a while, but not through it to this code.
        row.tag = null
        button.release()
        action.release()
        return arrayOf(host, expanded, fullPage, animator, volumeView, standIn)
    }

    /**
     * An animation under way addresses the animator's rows by their index, so this row's place is
     * kept, by an empty view.
     */
    private fun leaveShowHideAnimator(): View? {
        @Suppress("UNCHECKED_CAST")
        val rows = RINGER_ROWS.get(animator) as? Array<View?> ?: return null
        val at = rows.indexOf(row)
        if (at < 0) return null
        return View(context).also { rows[at] = it }
    }

    /** Brings a row added to a panel that has long been set up to the state the panel is in. */
    private fun takeOver(expanded: Boolean, fullPage: Boolean, animator: Any?, volumeView: View?, standIn: View?) {
        update(expanded, fullPage)
        if (animator != null && volumeView != null) {
            @Suppress("UNCHECKED_CAST")
            val rows = RINGER_ROWS.get(animator) as? Array<View?>
            val at = if (standIn == null) -1 else rows?.indexOf(standIn) ?: -1
            if (rows != null && at >= 0) {
                rows[at] = row
                joined(animator, volumeView)
            } else {
                joinShowHideAnimator(animator, volumeView)
            }
        }
    }

    /** While it fades out the row lives in the overlay, and still belongs to this panel. */
    val isAlive get() = row.parent === buttonLayout || fadingOut

    // ---------------------------------------------------------------- state

    private fun render(new: AncState) {
        val availabilityChanged = !rendered || new.available != state.available
        rendered = true
        state = new
        update()
        if (availabilityChanged) refreshPanelSize()
    }

    /**
     * Brings the control to what the headset, the options and the panel ask for. Everything that
     * changes one of them ends up here, and passes only what it knows to be new. It does nothing where
     * nothing changed, so it can be called for every callback of the plugin.
     *
     * [fullPage] is taken from the plugin's call, because its motion helper, which keeps it too, is only
     * told afterwards. [restyle] is for a change that cannot be seen from here, of the material or of the
     * plugin's dimensions. With [transition] the panel starts to expand. Then, and whenever else the
     * panel is on screen, the control moves with M3's fade through: the row leaving the panel fades out
     * while the panel starts to move, and the round button beside the panel fades in, sliding outwards,
     * once the panel has largely reached its new size.
     */
    fun update(
        expanded: Boolean = this.expanded,
        fullPage: Boolean = this.fullPage,
        restyle: Boolean = false,
        transition: Boolean = false,
    ) {
        this.expanded = expanded
        this.fullPage = fullPage
        // The plugin measures next where its expand animation ends.
        if (transition) panelResize?.finish()
        // Also while nothing is shown, so that the control is styled again once it is.
        if (restyle) styled = null
        val look = Look(spot(state.available, expanded), expanded, fullPage, state.mode, state.next)
        if (look.spot != Spot.HIDDEN && look != styled) {
            style(look)
            styled = look
        }
        place(look, transition)
        val shown = host.visibility == View.VISIBLE
        if (shown != hostShown) {
            hostShown = shown
            if (state.available) refreshPanelSize()
        }
    }

    /**
     * Where the control goes. During a call, and on the cover screen of a flip phone, the plugin hides
     * its own buttons, and the row in the panel with them. The control then counts as hidden, so that
     * the panel is not made taller for it and no button stands beside the panel.
     */
    private fun spot(available: Boolean, expanded: Boolean): Spot =
        if (available && host.visibility == View.VISIBLE) plan().spot(expanded) else Spot.HIDDEN

    /** Styles the control in the spot it is in, or about to enter. A row that fades out keeps its look. */
    private fun style(look: Look) {
        if (look.spot == Spot.SIDE) {
            sideButton().setMode(look.mode, tint(look.mode))
            return
        }
        button.setExpanded(look.expanded)
        button.setMode(look.mode, tint(look.mode))
        button.blur.contentDescription = description(look)
        styleAction()
    }

    private fun place(look: Look, transition: Boolean) {
        val inPanel = look.spot == Spot.PANEL
        val rowShown = row.visibility == View.VISIBLE && !fadingOut
        val fades = transition || onScreen(host)
        if (inPanel && !rowShown) {
            val from = if (fadingOut) row.alpha else 0f
            finishFadeOut()
            row.visibility = View.VISIBLE
            if (fades) fadeInRow(from)
        } else if (!inPanel && rowShown) {
            if (fades && isAlive && row.width > 0) fadeOutRow() else hideRow()
        }
        divider.visibility = if (inPanel) View.VISIBLE else View.GONE
        // The plugin sizes its divider after the control was styled for the new panel state.
        syncDividerSize()
        // It belongs to the row, and fades out with it.
        if (!fadingOut) timer.visibility = if (inPanel && look.expanded) View.VISIBLE else View.GONE
        if (look.spot == Spot.SIDE) {
            sideButton().show(look.expanded, animate = transition, delayed = fades && rowShown)
        } else {
            side?.hide(animate = transition)
        }
    }

    /**
     * Showing or hiding the row changes the panel height, which the plugin recomputes in
     * updateVolumePanelSize. That does not refresh the shadow behind the panel, so the motion
     * helper's updateShadowState follows. A panel on screen gets there smoothly, once a row that leaves
     * it is nearly gone, unless the plugin animates it itself.
     */
    private fun refreshPanelSize() {
        host.removeCallbacks(resize)
        host.post(resize)
    }

    private fun resizePanel(smooth: Boolean) {
        val dialogView = host.parent
        val motion = MOTION.get(dialogView)
        val resize = {
            // The page state is the plugin's own and stays as it is; only the height is recomputed.
            UPDATE_PANEL_SIZE.invokeQuietly(dialogView, FULL_PAGE.get(motion) == true, MULTIPLE_PAGES.get(motion) == true)
            UPDATE_SHADOW.invokeQuietly(motion)
        }
        val resizing = (dialogView as? View)?.takeIf { smooth && onScreen(it) && IS_ANIMATING.call(motion) == false }
            ?.let { panelResize ?: PanelResize(panelRoot(), it).also { new -> panelResize = new } }
            ?.takeIf { !it.isTaken() }
        if (resizing == null) {
            panelResize?.finish()
            resize()
            return
        }
        resizing.animate(if (fadingOut) RESIZE_DELAY_MS else 0L, resize) {
            if (expanded) {
                if (dialog) measureExpanded(motion)
            } else {
                // The collapsed panel's shadow is placed by where the panel stands, which is known only now.
                UPDATE_SHADOW.invokeQuietly(motion)
            }
        }
    }

    /**
     * The dialog's collapse animation starts from what the plugin measured as the dialog expanded, so it
     * has to measure the new size. That also lists the volume columns shown now, while the animation
     * keeps one value for each column there was at the expand and fails on any more. With another number
     * of them the old measurement stays.
     */
    private fun measureExpanded(motion: Any?) {
        val animator = EXPAND_ANIMATOR.get(motion) ?: return
        val measured = MEASURED.get(animator) ?: return
        val columns = MEASURED_COLUMNS.get(animator) as? List<*>
        MEASURE_EXPANDED.invokeQuietly(animator)
        val complete = MEASURED.get(animator) !== measured
        if (complete && (MEASURED_COLUMNS.get(animator) as? List<*>)?.size == columns?.size) return
        MEASURED.set(animator, measured)
        MEASURED_COLUMNS.set(animator, columns)
    }

    /** A view is laid out anew each time it is attached, so a panel that is about to appear does not count. */
    private fun onScreen(view: View) = view.isShown && view.isLaidOut

    private fun description(look: Look): String = when (look.mode) {
        AncMode.NOISE_CANCELLING -> if (look.next == AncMode.OFF) context.localized("Noise cancelling. Tap to turn off", "降噪模式，点击关闭")
        else context.localized("Noise cancelling. Tap for transparency", "降噪模式，点击切换到通透模式")
        AncMode.TRANSPARENCY -> if (look.next == AncMode.OFF) context.localized("Transparency. Tap to turn off", "通透模式，点击关闭")
        else context.localized("Transparency. Tap for noise cancelling", "通透模式，点击切换到降噪模式")
        AncMode.OFF -> context.localized("Noise control off. Tap for noise cancelling", "降噪已关闭，点击开启降噪")
    }

    private fun tint(mode: AncMode): Int = when (mode) {
        AncMode.TRANSPARENCY -> Res.color(context, "vp_o3_dnd_on", 0xFF7767F9.toInt())
        AncMode.NOISE_CANCELLING -> Res.color(context, "vp_o3_silent_on", 0xFFFF4F3F.toInt())
        AncMode.OFF -> Res.color(context, "vp_o3_silent_off", 0xFFFFFFFF.toInt())
    }

    private fun plan(): Plan = Planner.plan(context, dialog, rowHeight() + dividerGap(), collapsedRowHeight() + collapsedGap())

    /**
     * The height this row adds to the [expanded] or the collapsed panel: zero unless the row is in that
     * panel. The plugin sizes a panel while attaching it, before this row's listener is added again, and
     * [state] is then the one of the last showing.
     */
    fun extraHeight(expanded: Boolean): Int {
        val available = (if (host.isAttachedToWindow) state else controller.current()).available
        return when {
            spot(available, expanded) != Spot.PANEL -> 0
            expanded -> rowHeight() + dividerGap()
            else -> collapsedRowHeight() + collapsedGap()
        }
    }

    /** The row comes in once the panel has mostly made room for it. */
    private fun fadeInRow(from: Float) {
        row.alpha = from
        row.animate().alpha(1f).setStartDelay(ROW_ENTER_DELAY_MS).setDuration(ROW_ENTER_MS).setInterpolator(FADE).start()
    }

    private fun hideRow() {
        row.animate().cancel()
        row.alpha = 1f
        row.visibility = View.GONE
    }

    /**
     * The row leaves the layout at once, so the plugin measures the panel without it, and is drawn
     * in the button layout's overlay while it fades. Views in an overlay keep their hardware
     * rendering, so the row's material stays as it was.
     */
    private fun fadeOutRow() {
        fadeIndex = buttonLayout.indexOfChild(row)
        fadeParams = row.layoutParams
        fadingOut = true
        buttonLayout.overlay.add(row)
        row.animate().cancel()
        row.animate().alpha(0f).setStartDelay(0).setDuration(ROW_EXIT_MS).setInterpolator(FADE)
            .withEndAction { guarded("row not put back") { finishFadeOut() } }.start()
    }

    private fun finishFadeOut() {
        if (!fadingOut) return
        fadingOut = false
        row.animate().cancel()
        buttonLayout.overlay.remove(row)
        row.visibility = View.GONE
        row.alpha = 1f
        buttonLayout.addView(row, fadeIndex.coerceIn(0, buttonLayout.childCount), fadeParams ?: row.layoutParams)
    }

    // ---------------------------------------------------------------- native callbacks

    /** Copies the do-not-disturb row's animated frame; runs on every expand/collapse frame. */
    fun syncFrame() {
        // The plugin runs the first frame of the expand animation in its own pre-draw pass, which can
        // come after the one in which the button beside the panel was placed.
        side?.follow()
        if (row.visibility != View.VISIBLE || !isAlive || dndRow.width == 0 || dndRow.height == 0) return
        // The plugin widens the gap between its rows over the animation by moving them. The divider
        // view between them has the final height from the start.
        val gap = ringerRow?.let { dndRow.top - it.bottom }?.takeIf { it > 0 }
            ?: nativeDivider.height.takeIf { it > 0 } ?: dividerGap()
        val top = dndRow.bottom + gap
        divider.setLeftTopRightBottom(dndRow.left, dndRow.bottom, dndRow.right, top)
        row.setLeftTopRightBottom(dndRow.left, top, dndRow.right, top + dndRow.height)
        copyBounds(dndBlur, button.blur)
        copyBounds(dndStandard, button.standard)
        copyBounds(dndIcon, button.icon)
        if (dndTimer != null && timer.visibility == View.VISIBLE) {
            copyBounds(dndTimer, timer)
            timer.alpha = dndTimer.alpha
            timer.pivotX = dndTimer.pivotX
            timer.pivotY = dndTimer.pivotY
            timer.scaleX = dndTimer.scaleX
            timer.scaleY = dndTimer.scaleY
        }
    }

    /**
     * While the panel expands, the plugin raises its own buttons, so that their timers come out from
     * underneath. The disconnect button comes out from under this row's button the same way.
     */
    fun syncElevation() {
        button.blur.translationZ = dndBlur?.translationZ ?: return
    }

    /**
     * Overscroll and drag stretch move the silent and do-not-disturb rows by an arithmetic
     * progression. This row sits one step below do-not-disturb, so it moves one more step. Pressing
     * the slider also shrinks the plugin's buttons, all by the same amount.
     */
    private fun followSlide() {
        val dnd = dndBlur ?: return
        val ringer = ringerBlur ?: return
        row.translationY = 2f * dnd.translationY - ringer.translationY
        button.blur.scaleX = dnd.scaleX
        button.blur.scaleY = dnd.scaleY
    }

    /** Adds the button beside the panel to the part of the window that takes touches. */
    fun addTouchRegion(region: Region) {
        side?.addTouchRegion(region)
    }

    /** Lets the native show/hide animation move this row along with the two native rows. */
    fun joinShowHideAnimator(animator: Any, volumeView: View) {
        val rows = RINGER_ROWS.get(animator) as? Array<*> ?: return
        if (row in rows) return
        @Suppress("UNCHECKED_CAST")
        val extended = (rows as Array<View?>).copyOf(rows.size + 1).also { it[rows.size] = row }
        RINGER_ROWS.set(animator, extended)
        val positions = (RINGER_ROWS_X.get(animator) as? Array<*>)?.map { it as? Float ?: 0f } ?: emptyList()
        val extendedX = Array(extended.size) { positions.getOrNull(it) ?: 0f }
        extendedX[extended.size - 1] = row.x + volumeView.x
        RINGER_ROWS_X.set(animator, extendedX)
        joined(animator, volumeView)
    }

    private fun joined(animator: Any, volumeView: View) {
        this.animator = animator
        this.volumeView = volumeView
        Diagnostics.ok("anc_row_animation", "joined the show and hide animation")
    }

    /** The disconnect button always has the expanded style, stretched to the timer bar's size. */
    private fun styleAction() {
        action.setExpanded(true)
        val width = actionWidth()
        val height = rowHeight()
        (action.view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.width != width || lp.height != height || lp.marginStart != actionMargin()) {
                lp.width = width
                lp.height = height
                lp.marginStart = actionMargin()
                action.view.layoutParams = lp
            }
        }
        setSize(action.standard, width, height)
        setSize(action.blur, width, height)
        action.applyStyle()
        action.icon.visibility = View.GONE
        actionText.setTextColor(Res.color(context, "vp_o3_silent_off", 0xFFFFFFFF.toInt()))
    }

    private fun syncDividerSize() {
        val source = nativeDivider.layoutParams ?: return
        val target = divider.layoutParams ?: return
        if (target.width != source.width || target.height != source.height) {
            target.width = source.width
            target.height = source.height
            divider.layoutParams = target
        }
    }

    // ---------------------------------------------------------------- side button

    private fun sideButton(): SideButton = side ?: SideButton(
        host, dndRow, panelRoot(), dialog, onTap = { tapped(::toggle) }, onLongPress = controller::disconnect,
    ).also { side = it }

    // ---------------------------------------------------------------- dimensions

    private fun rowHeight() = if (dialog) Res.dimen(context, "o3_miui_ringer_btn_height_expended", 56f)
    else Res.dimen(context, "o3_miui_ringer_btn_height_cc", 60f)

    private fun dividerGap() = if (dialog) Res.dimen(context, "o3_miui_volume_ringer_divider_height", 14f)
    else Res.dimen(context, "o3_miui_volume_ringer_divider_height_cc", 16f)

    private fun collapsedRowHeight() = if (dialog) Res.dimen(context, "o3_miui_ringer_btn_height", 40f)
    else Res.dimen(context, "o3_miui_ringer_btn_height_cc", 60f)

    /** Collapsed, the plugin sets the gap between its rows to the panel's own footer margin. */
    private fun collapsedGap() = if (dialog) Res.dimen(context, "miui_volume_footer_margin_top", 10f)
    else Res.dimen(context, "o3_miui_volume_ringer_divider_height_cc", 16f)

    private fun actionMargin() = if (dialog) Res.dimen(context, "miui_volume_timer_margin_left", 12f)
    else Res.dimen(context, "miui_volume_timer_margin_left_cc", 16f)

    /** Follows the native timer slider: 152dp, 206dp with a full page of volume columns, 204dp in Control Center. */
    private fun actionWidth(): Int = when {
        !dialog -> Res.dimen(context, "miui_volume_timer_seekbar_width_cc", 204f)
        fullPage -> Res.dimen(context, "miui_volume_timer_seekbar_width_4stream", 206f)
        else -> Res.dimen(context, "miui_volume_timer_seekbar_width", 152f)
    }

    /** MiuiRingerModeLayout, then MiuiVolumeDialogView, then the root that also holds blur_frame. */
    private fun panelRoot(): ViewGroup =
        (host.parent?.parent as? ViewGroup) ?: (host.parent as? ViewGroup) ?: host.rootView as ViewGroup

    /** All that the control's style depends on. */
    private data class Look(val spot: Spot, val expanded: Boolean, val fullPage: Boolean, val mode: AncMode, val next: AncMode)

    companion object {
        private val NEED_SHOW_DIALOG = FieldRef("mNeedShowDialog")
        private val RINGER_ROWS = FieldRef("mRingerBtnLayouts")
        private val RINGER_ROWS_X = FieldRef("ringerBtnLayoutsX")
        private val HAPTIC_FEEDBACK = MethodRef("performHapticFeedback")
        private val UPDATE_PANEL_SIZE = MethodRef("updateVolumePanelSize", Boolean::class.java, Boolean::class.java)
        private val UPDATE_SHADOW = MethodRef("updateShadowState")
        private val IS_ANIMATING = MethodRef("isAnimating")
        private val EXPAND_ANIMATOR = FieldRef("mVolumeExpandCollapsedAnimator")
        private val MEASURE_EXPANDED = MethodRef("calculateToViewValues")
        private val MEASURED = FieldRef("animValue")
        private val MEASURED_COLUMNS = FieldRef("volumeColumnList")
        private val MOTION = FieldRef("mMotion")
        private val FULL_PAGE = FieldRef("mIsFullPage")
        private val MULTIPLE_PAGES = FieldRef("mHasMultiplePages")

        private const val ROW_EXIT_MS = 150L
        private const val ROW_ENTER_DELAY_MS = 100L
        private const val ROW_ENTER_MS = 150L
        private const val RESIZE_DELAY_MS = 100L

        /** Weak values: each row holds its host, which would otherwise keep the key alive. */
        private val rows = WeakHashMap<View, WeakReference<AncRow>>()

        init {
            // One listener for every panel, because the plugin builds new ones for as long as it runs.
            HookOptions.addListener {
                rows.values.mapNotNull { it.get() }.filter { it.isAlive }
                    .forEach { guarded("row not updated for the options") { it.onOptionsChanged() } }
            }
        }

        /** The row injected into [host], creating it the first time. */
        fun inject(host: Any?) {
            val ringer = host as? ViewGroup ?: return
            if (Generation.retired || rows[ringer]?.get() != null) return
            try {
                val buttonLayout = ringer.requireByName("miui_ringer_btn_layout") as ViewGroup
                val dnd = ringer.requireByName("dnd_layout")
                val divider = ringer.requireByName("miui_volume_ringer_divider")
                rows[ringer] = WeakReference(AncRow(ringer, buttonLayout, dnd, divider))
                Diagnostics.ok("anc_row", "injected")
            } catch (t: Throwable) {
                Diagnostics.failed("anc_row", t)
            }
        }

        /**
         * Takes every row out of its panel before a hot reload, and returns what [adopt] needs to put
         * new ones in. A panel on screen gets its own size back. Main thread only.
         */
        fun releaseAll(): Array<Any?> {
            val all = rows.values.mapNotNull { it.get() }
            rows.clear()
            return all.mapNotNull { row ->
                // One panel that fails must not keep the others from being handed over.
                try {
                    row.release().also { if (row.host.isAttachedToWindow) row.resizePanel(smooth = false) }
                } catch (t: Throwable) {
                    HookLog.w("row not released before a hot reload", t)
                    null
                }
            }.toTypedArray()
        }

        /** Adds a row to a panel an earlier copy of the module had one in, see [release]. Main thread only. */
        fun adopt(panel: Any?) {
            try {
                // The version before this one wrote the array, and may have written less.
                val saved = panel as? Array<*> ?: return
                val host = saved.getOrNull(0)
                inject(host)
                of(host)?.takeOver(
                    expanded = saved.getOrNull(1) == true,
                    fullPage = saved.getOrNull(2) == true,
                    animator = saved.getOrNull(3),
                    volumeView = saved.getOrNull(4) as? View,
                    standIn = saved.getOrNull(5) as? View,
                )
            } catch (t: Throwable) {
                Diagnostics.failed("anc_row", t)
            }
        }

        fun of(host: Any?): AncRow? = (host as? View)?.let { rows[it]?.get() }?.takeIf { it.isAlive }

        /**
         * The row of the panel of the given kind. A rebuilt panel can leave an old one behind until
         * it is collected, so a panel that is attached to a window wins, and otherwise the newest:
         * the plugin lays a panel out while attaching it, before the panel's children count as
         * attached.
         */
        fun forPanel(dialog: Boolean): AncRow? = rows.values.mapNotNull { it.get() }.filter { it.isAlive && it.dialog == dialog }
            .let { rows -> rows.firstOrNull { it.host.isAttachedToWindow } ?: rows.maxByOrNull { it.serial } }

        /**
         * The slide listener does not tell which panel it moves; each row follows its own neighbours.
         * This runs several times a frame, so it builds no list of the rows.
         */
        fun syncSlide() {
            for (ref in rows.values) ref.get()?.takeIf { it.isAlive }?.followSlide()
        }

        private var nextSerial = 0

        private fun wrapHeight(view: View?) {
            val lp = view?.layoutParams ?: return
            if (lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = lp
            }
        }

        private fun copyBounds(source: View?, target: View) {
            source ?: return
            target.setLeftTopRightBottom(source.left, source.top, source.right, source.bottom)
        }

        private fun setSize(view: View, width: Int, height: Int) {
            val lp = view.layoutParams ?: return
            if (lp.width != width || lp.height != height) {
                lp.width = width
                lp.height = height
                view.layoutParams = lp
            }
        }
    }
}
