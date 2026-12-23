package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import io.github.lcebot.mivolumeenhanced.hook.core.MethodRef
import io.github.lcebot.mivolumeenhanced.hook.core.Res
import io.github.lcebot.mivolumeenhanced.hook.core.find
import io.github.lcebot.mivolumeenhanced.hook.core.requireByName
import io.github.lcebot.mivolumeenhanced.hook.headset.AncMode

/**
 * One of the plugin's own ringer buttons, built from its miui_ringer_mode_layout and styled by its
 * RingerButtonHelper, so material, blur and press feedback are native. [host] is the panel's
 * MiuiRingerModeLayout. The button is not added to [parent], which only gives the layout parameters.
 *
 * The plugin's expanded style counts on the panel's blurred background behind the button, and some of
 * its variants have no blur of their own. A [floating] button is expanded in size but has no panel
 * behind it, so it takes the material of the collapsed buttons, which float as well.
 */
class RingerButton(private val host: ViewGroup, parent: ViewGroup? = null, private val floating: Boolean = false) {
    val view: ViewGroup = inflate(host.context, parent)

    /** The round background, which carries the blur and takes the clicks. */
    val blur: View = view.requireByName("bg_blur")
    val standard: ViewGroup = view.requireByName("miui_standard_btn") as ViewGroup
    val icon: ImageView = view.requireByName("icon") as ImageView

    /** The space beside the button that the plugin gives to a timer in the expanded panel. */
    val timer: ViewGroup = view.requireByName("timer_layout") as ViewGroup

    private val helper: Any = createHelper(host, view)
    private var glyph: AncIcon? = null

    /** The helper's own listener, added before this one, can put the expanded style on a [floating] button. */
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = applyMaterial()

        override fun onViewDetachedFromWindow(v: View) = Unit
    }

    init {
        blur.addOnAttachStateChangeListener(attachListener)
    }

    /** Shows [mode]: the button is on for any mode but off. */
    fun setMode(mode: AncMode, tint: Int) {
        SET_RINGER_MODE.invokeQuietly(helper, mode != AncMode.OFF)
        applyStyle()
        // applyButtonState can put the native icon back, so the glyph is set every time.
        val drawable = glyph?.takeIf { it.mode == mode } ?: AncIcon(mode).also { glyph = it }
        icon.setImageDrawable(drawable)
        icon.imageTintList = ColorStateList.valueOf(tint)
    }

    /** Gives the button the size it has in the expanded or the collapsed panel. The style follows with [applyStyle]. */
    fun setExpanded(expanded: Boolean) = ON_EXPANDED.invokeQuietly(helper, expanded, true)

    /**
     * Applies the on or off state and the material. applyButtonState alone is not enough: it leaves
     * out the advanced material unless the expanded or the on/off state changed since the last call,
     * and a forced onExpanded, which follows whenever the plugin sets up or resizes the panel, counts
     * as such a call without applying anything. A button that is first styled after that, because the
     * headset was not known yet, would have no blur until it is switched on or off.
     */
    fun applyStyle() {
        APPLY_STATE.invokeQuietly(helper)
        applyMaterial()
    }

    /** Does nothing unless the advanced material is in effect; applyButtonState always applies the default one. */
    private fun applyMaterial() {
        APPLY_MATERIAL.invokeQuietly(helper)
        if (floating && isAdvancedMaterial(host)) APPLY_COLLAPSED_STYLE.invokeQuietly(helper)
    }

    /** Lets go of what belongs to the module. The plugin's animations can hold on to the view for a while. */
    fun release() {
        blur.removeOnAttachStateChangeListener(attachListener)
        blur.setOnClickListener(null)
        blur.setOnLongClickListener(null)
        icon.setImageDrawable(null)
    }

    private companion object {
        val SET_RINGER_MODE = MethodRef("setRingerMode", Boolean::class.java)
        val APPLY_STATE = MethodRef("applyButtonState")
        val APPLY_MATERIAL = MethodRef("applyAdvancedMaterialForced")
        val APPLY_COLLAPSED_STYLE = MethodRef("applyCollapsedStyle")
        val IS_ADVANCED_MATERIAL = MethodRef("isAdvancedMaterialEffective", Context::class.java)
        val ON_EXPANDED = MethodRef("onExpanded", Boolean::class.java, Boolean::class.java)

        fun inflate(context: Context, parent: ViewGroup?): ViewGroup {
            val template = Res.id(context, "layout", "miui_ringer_mode_layout")
            require(template != 0) { "miui_ringer_mode_layout missing" }
            return LayoutInflater.from(context).inflate(template, parent, false) as ViewGroup
        }

        /** The collapsed style removes the default material's background, so it must not be applied to that. */
        fun isAdvancedMaterial(host: ViewGroup): Boolean {
            val util = host.javaClass.classLoader?.find("com.android.systemui.miui.volume.Util") ?: return false
            return runCatching { IS_ADVANCED_MATERIAL.resolve(util)?.invoke(null, host.context) }.getOrNull() == true
        }

        fun createHelper(host: ViewGroup, view: View): Any {
            val type = host.javaClass.declaredClasses.firstOrNull { it.simpleName == "RingerButtonHelper" }
                ?: throw ClassNotFoundException("${host.javaClass.name}\$RingerButtonHelper")
            return type.getDeclaredConstructor(host.javaClass, View::class.java, Boolean::class.java, Boolean::class.java)
                .apply { isAccessible = true }.newInstance(host, view, false, false)
        }
    }
}
