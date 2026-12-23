package io.github.lcebot.mivolumeenhanced.hook.systemui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import io.github.lcebot.mivolumeenhanced.hook.core.MethodRef
import io.github.lcebot.mivolumeenhanced.hook.core.Res
import io.github.lcebot.mivolumeenhanced.hook.core.requireByName
import io.github.lcebot.mivolumeenhanced.hook.headset.AncMode

/**
 * One of the plugin's own ringer buttons, built from its miui_ringer_mode_layout and styled by its
 * RingerButtonHelper, so material, blur and press feedback are native. [host] is the panel's
 * MiuiRingerModeLayout. The button is not added to [parent], which only gives the layout parameters.
 */
class RingerButton(host: ViewGroup, parent: ViewGroup? = null) {
    val view: ViewGroup = inflate(host.context, parent)

    /** The round background, which carries the blur and takes the clicks. */
    val blur: View = view.requireByName("bg_blur")
    val standard: ViewGroup = view.requireByName("miui_standard_btn") as ViewGroup
    val icon: ImageView = view.requireByName("icon") as ImageView

    /** The space beside the button that the plugin gives to a timer in the expanded panel. */
    val timer: ViewGroup = view.requireByName("timer_layout") as ViewGroup

    private val helper: Any = createHelper(host, view)
    private var glyph: AncIcon? = null

    /** Shows [mode]: the button is on for any mode but off. */
    fun setMode(mode: AncMode, tint: Int) {
        SET_RINGER_MODE.invokeQuietly(helper, mode != AncMode.OFF)
        applyState()
        // applyButtonState can put the native icon back, so the glyph is set every time.
        val drawable = glyph?.takeIf { it.mode == mode } ?: AncIcon(mode).also { glyph = it }
        icon.setImageDrawable(drawable)
        icon.imageTintList = ColorStateList.valueOf(tint)
    }

    fun onExpanded(expanded: Boolean, force: Boolean) = ON_EXPANDED.invokeQuietly(helper, expanded, force)

    /**
     * Applies the on or off state. The plugin skips the advanced material here unless the expanded or
     * the on/off state changed since the last call; [applyMaterial] applies it regardless.
     */
    fun applyState() = APPLY_STATE.invokeQuietly(helper)

    fun applyMaterial() = APPLY_MATERIAL.invokeQuietly(helper)

    /** Lets go of what belongs to the module. The plugin's animations can hold on to the view for a while. */
    fun release() {
        blur.setOnClickListener(null)
        blur.setOnLongClickListener(null)
        icon.setImageDrawable(null)
    }

    private companion object {
        val SET_RINGER_MODE = MethodRef("setRingerMode", Boolean::class.java)
        val APPLY_STATE = MethodRef("applyButtonState")
        val APPLY_MATERIAL = MethodRef("applyAdvancedMaterialForced")
        val ON_EXPANDED = MethodRef("onExpanded", Boolean::class.java, Boolean::class.java)

        fun inflate(context: Context, parent: ViewGroup?): ViewGroup {
            val template = Res.id(context, "layout", "miui_ringer_mode_layout")
            require(template != 0) { "miui_ringer_mode_layout missing" }
            return LayoutInflater.from(context).inflate(template, parent, false) as ViewGroup
        }

        fun createHelper(host: ViewGroup, view: View): Any {
            val type = host.javaClass.declaredClasses.firstOrNull { it.simpleName == "RingerButtonHelper" }
                ?: throw ClassNotFoundException("${host.javaClass.name}\$RingerButtonHelper")
            return type.getDeclaredConstructor(host.javaClass, View::class.java, Boolean::class.java, Boolean::class.java)
                .apply { isAccessible = true }.newInstance(host, view, false, false)
        }
    }
}
