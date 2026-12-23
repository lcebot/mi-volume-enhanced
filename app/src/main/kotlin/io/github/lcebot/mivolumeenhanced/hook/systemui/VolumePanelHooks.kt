package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.content.Context
import android.graphics.Region
import android.view.View
import io.github.lcebot.mivolumeenhanced.hook.core.Diagnostics
import io.github.lcebot.mivolumeenhanced.hook.core.FieldRef
import io.github.lcebot.mivolumeenhanced.hook.core.MethodRef
import io.github.lcebot.mivolumeenhanced.hook.core.after
import io.github.lcebot.mivolumeenhanced.hook.core.around
import io.github.lcebot.mivolumeenhanced.hook.core.before
import io.github.lcebot.mivolumeenhanced.hook.core.boolArg
import io.github.lcebot.mivolumeenhanced.hook.core.find
import io.github.lcebot.mivolumeenhanced.hook.core.findByName
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Every hook on the HyperOS volume plugin (classes under com.android.systemui.miui.volume). */
object VolumePanelHooks {
    private const val PKG = "com.android.systemui.miui.volume."

    private val ANIMATOR_RINGER_LAYOUT = FieldRef("mRingerModeLayout")
    private val MOTION_RINGER_LAYOUT = FieldRef("mRingerModeLayout")
    private val SLIDE_LISTENER = FieldRef("mAnimListener")
    private val GET_DELAY_X = MethodRef("getDelayX")
    private val SET_DELAY_X = MethodRef("setDelayX", Long::class.java)
    private val TOUCH_REGION = FieldRef("touchableRegion")
    private val SLIDE_MOVES = setOf("setRingerY", "setDndY", "setScale")

    /** The plugin loader whose slide listener is hooked; a reloaded plugin has a listener class of its own. */
    @Volatile private var slideListenerLoader: ClassLoader? = null

    /** Runs before the plugin creates its dialog, whose animators are set up only once. */
    fun install(xposed: XposedInterface, loader: ClassLoader) {
        val ringerLayout = loader.find(PKG + "MiuiRingerModeLayout") ?: error("MiuiRingerModeLayout missing")
        hookRingerLayout(xposed, ringerLayout)
        section("row_style") { hookRowStyle(xposed, ringerLayout) }
        section("panel_height") { hookPanelHeight(xposed, loader) }
        section("panel_motion") { hookMotion(xposed, loader) }
        section("side_button") { hookDialogView(xposed, loader) }
        section("show_hide") { hookShowHideAnimator(xposed, loader) }
        section("expand_animation") { hookExpandAnimator(xposed, loader) }
        section("slide") { hookSlideAnim(xposed, loader) }
    }

    private inline fun section(id: String, block: () -> Unit) {
        try {
            block()
            Diagnostics.ok(id, "hooked")
        } catch (t: Throwable) {
            Diagnostics.failed(id, t)
        }
    }

    private fun hookRingerLayout(xposed: XposedInterface, type: Class<*>) {
        // Both are looked up first, so that a plugin without one of them gets no row it cannot update.
        val inflated = type.getDeclaredMethod("onFinishInflate")
        val expanded = type.getDeclaredMethod("updateExpandedH", Boolean::class.java, Boolean::class.java)
        xposed.after(inflated, "ringer-inflate") { chain, _ -> AncRow.inject(chain.thisObject) }
        xposed.after(expanded, "ringer-expanded") { chain, _ ->
            AncRow.of(chain.thisObject)?.update(expanded = chain.boolArg(0))
        }
    }

    /** The points at which the plugin resizes or restyles its own two rows. */
    private fun hookRowStyle(xposed: XposedInterface, type: Class<*>) {
        // The argument tells whether the volume columns fill a page of four, which widens the panel.
        xposed.after(type.getDeclaredMethod("updateResources", Boolean::class.java), "ringer-resources") { chain, _ ->
            AncRow.of(chain.thisObject)?.update(fullPage = chain.boolArg(0), restyle = true)
        }
        xposed.after(type.getDeclaredMethod("onMaterialModeChanged"), "ringer-material") { chain, _ ->
            AncRow.of(chain.thisObject)?.update(restyle = true)
        }
        xposed.after(type.getDeclaredMethod("prepareCollapsedBlurForShowAnimation"), "ringer-collapsed-blur") { chain, _ ->
            AncRow.of(chain.thisObject)?.update(expanded = false, restyle = true)
        }
    }

    /**
     * getHeight(context, needShowDialog, expanded, hasPageIndicator) is the panel height the plugin
     * uses for the expanded background and for centring either panel. The ANC row's height is added
     * for each state in which the row is in the panel, and only for the panel kind the call is about.
     */
    private fun hookPanelHeight(xposed: XposedInterface, loader: ClassLoader) {
        val res = loader.find(PKG + "MiuiVolumeDialogRes") ?: error("MiuiVolumeDialogRes missing")
        val getHeight = res.getDeclaredMethod(
            "getHeight", Context::class.java, Boolean::class.java, Boolean::class.java, Boolean::class.java,
        )
        val getMarginTop = res.getDeclaredMethod(
            "getMarginTop", Context::class.java, Boolean::class.java, Boolean::class.java, Int::class.java, Int::class.java,
        )
        Planner.attach(getHeight, getMarginTop)
        xposed.around(getHeight, "res-height") { chain ->
            val result = chain.proceed()
            if (result !is Int || Planner.isMeasuringBase()) return@around result
            val row = AncRow.forPanel(chain.boolArg(1))
            val extra = row?.extraHeight(expanded = chain.boolArg(2)) ?: 0
            if (extra > 0) Diagnostics.hit("panel_height_extra", "+$extra px")
            result + extra
        }
        deoptimizeCallers(xposed, loader, res)
    }

    /**
     * getHeight is little more than a resource lookup, and ART inlines methods that small into their
     * callers when it compiles the plugin. An inlined copy never reaches the hook: the background
     * keeps the native height and the stacked row sits below it. Deoptimizing the callers makes them
     * call the hooked method again. The callers are the panel's layout paths, which run a few times
     * per show, so running them interpreted costs nothing noticeable.
     */
    private fun deoptimizeCallers(xposed: XposedInterface, loader: ClassLoader, res: Class<*>) {
        val motion = loader.find(PKG + "MiuiVolumeDialogMotion") ?: error("MiuiVolumeDialogMotion missing")
        val layout = setOf("getCollapsedStates", "getExpandedStates", "updateExpandBgSize")
        val targets = res.declaredMethods.toList() + motion.declaredMethods.filter { it.name in layout }
        val (done, failed) = targets.filter { !Modifier.isAbstract(it.modifiers) }.partition { deoptimize(xposed, it) }
        Diagnostics.ok("panel_height_deopt", "${done.size} deoptimized, ${failed.size} not")
    }

    private fun deoptimize(xposed: XposedInterface, method: Method) = runCatching { xposed.deoptimize(method) }.getOrDefault(false)

    /**
     * updateStateToExpand applies the target layout and then registers the pre-draw pass that
     * measures where the expand animation ends. The row is brought to the target state before it runs,
     * so that measurement sees the final panel. The way back to the collapsed state needs no
     * transition, because the plugin takes it only once the panel is dismissed, out of sight.
     */
    private fun hookMotion(xposed: XposedInterface, loader: ClassLoader) {
        val motion = loader.find(PKG + "MiuiVolumeDialogMotion") ?: error("MiuiVolumeDialogMotion missing")
        xposed.before(motion.getDeclaredMethod("updateStateToExpand", Boolean::class.java), "motion-expand") { chain ->
            AncRow.of(MOTION_RINGER_LAYOUT.get(chain.thisObject))?.update(expanded = chain.boolArg(0), transition = chain.boolArg(0))
        }
        xposed.after(motion.getDeclaredMethod("updateStates", Boolean::class.java), "motion-states") { chain, _ ->
            AncRow.of(MOTION_RINGER_LAYOUT.get(chain.thisObject))?.update()
        }
    }

    /**
     * The plugin hides its buttons without resizing the panel, so the row's height has to go with them.
     * The button beside the panel is not part of the plugin's view and has to follow it as well.
     */
    private fun hookDialogView(xposed: XposedInterface, loader: ClassLoader) {
        val view = loader.find(PKG + "MiuiVolumeDialogView") ?: error("MiuiVolumeDialogView missing")
        fun row(dialogView: Any?) = AncRow.of((dialogView as? View)?.findByName("miui_volume_ringer_layout"))
        xposed.after(view.getDeclaredMethod("updateFooterVisibility", Boolean::class.java), "dialog-footer") { chain, _ ->
            row(chain.thisObject)?.update()
        }
        // Small enough to be inlined into its callers, like getHeight.
        val callers = setOf("onStateChangedH", "reInit", "updateExpandedH")
        loader.find(PKG + "VolumePanelViewController")?.declaredMethods?.filter { it.name in callers }?.forEach { deoptimize(xposed, it) }
        val insets = view.declaredMethods.firstOrNull { it.name == "onComputeInternalInsets" } ?: error("onComputeInternalInsets missing")
        xposed.after(insets, "dialog-touch-region") { chain, _ ->
            // Expanded, the plugin sets no region, and the whole window takes touches.
            val region = TOUCH_REGION.get(chain.getArg(0)) as? Region
            if (region != null && !region.isEmpty) row(chain.thisObject)?.addTouchRegion(region)
        }
    }

    private fun hookShowHideAnimator(xposed: XposedInterface, loader: ClassLoader) {
        val animator = loader.find(PKG + "VolumeShowHideAnimator") ?: error("VolumeShowHideAnimator missing")
        val initView = animator.getDeclaredMethod("initView", View::class.java, View::class.java, View::class.java)
        xposed.after(initView, "show-hide-init") { chain, _ ->
            val volumeView = chain.getArg(0) as View
            AncRow.of(volumeView.findByName("miui_volume_ringer_layout"))?.joinShowHideAnimator(chain.thisObject, volumeView)
        }
        // The native show animation staggers its two rows; the third row gets the same delay step.
        loader.find(PKG + "VolumeShowHideAnimatorKt")?.let { kt ->
            val args = kt.getDeclaredMethod("createRingerButtonArgs", Boolean::class.java, Int::class.java, Float::class.java)
            xposed.after(args, "show-hide-delay") { chain, result ->
                if (chain.boolArg(0) && (chain.getArg(1) as Int) >= 2 && result != null) {
                    if ((GET_DELAY_X.call(result) as? Long ?: 0L) > 0L) SET_DELAY_X.invoke(result, 70L)
                }
            }
        }
    }

    private fun hookExpandAnimator(xposed: XposedInterface, loader: ClassLoader) {
        val animator = loader.find(PKG + "VolumeExpandCollapsedAnimator") ?: error("VolumeExpandCollapsedAnimator missing")
        val frame: Method = animator.declaredMethods.firstOrNull {
            it.name.startsWith("frameCallback\$lambda") && it.parameterCount == 2 && it.parameterTypes[0] == animator
        } ?: error("expand frame callback missing")
        xposed.after(frame, "expand-frame") { chain, _ ->
            AncRow.of(ANIMATOR_RINGER_LAYOUT.get(chain.getArg(0)))?.syncFrame()
        }
        val elevation = animator.getDeclaredMethod("setVolumeContainerTranslationZ", Boolean::class.java)
        xposed.after(elevation, "expand-elevation") { chain, _ ->
            AncRow.of(ANIMATOR_RINGER_LAYOUT.get(chain.thisObject))?.syncElevation()
        }
    }

    /**
     * Overscroll and drag stretch: SlideContainerAnim moves and scales the two native rows through an
     * AnimListener implementation. The listener is an interface, so the hooks go on the instance's
     * class once one exists.
     */
    private fun hookSlideAnim(xposed: XposedInterface, loader: ClassLoader) {
        val slide = loader.find(PKG + "SlideContainerAnim") ?: error("SlideContainerAnim missing")
        val capture: (Any?) -> Unit = { anim -> hookSlideListener(xposed, SLIDE_LISTENER.get(anim), loader) }
        slide.declaredConstructors.forEach { c ->
            xposed.after(c, "slide-ctor") { chain, _ -> capture(chain.thisObject) }
        }
        slide.declaredMethods.filter { it.name.startsWith("anim") || it.name == "initView" }.forEach { m ->
            xposed.after(m, "slide-${m.name}") { chain, _ -> capture(chain.thisObject) }
        }
    }

    /** Each change arrives in its own call, in no fixed order, so any of them updates the ANC row. */
    @Synchronized
    private fun hookSlideListener(xposed: XposedInterface, listener: Any?, loader: ClassLoader) {
        if (slideListenerLoader === loader || listener == null) return
        for (m in listener.javaClass.declaredMethods) {
            if (Modifier.isAbstract(m.modifiers)) continue
            val moves = m.name in SLIDE_MOVES && m.parameterCount == 2
            val resets = m.name == "resetView" && m.parameterCount == 0
            if (!moves && !resets) continue
            xposed.after(m, "slide-${m.name}") { _, _ -> AncRow.syncSlide() }
            slideListenerLoader = loader
        }
    }
}
