package io.github.mangi.eta.hook.system

import android.view.Display
import io.github.mangi.eta.hook.support.HookSupport
import java.lang.reflect.Field
import java.lang.reflect.Method

/** API 33 focus traversal, with our displays excluded from the user's top-focus selection. */
internal class LegacyVirtualDisplayFocus private constructor(
    private val root: Any,
    private val topField: Field,
    private val focusedApps: MutableMap<Int, Any?>,
    private val displays: List<DisplayEntry>,
    private val focusRoutes: List<Pair<Any, Method>>,
) {
    fun update(mode: Int, updateInputWindows: Boolean): Boolean {
        focusedApps.clear()
        var changed = false
        var top = Display.INVALID_DISPLAY
        for (entry in displays) {
            // API 33's native per-display traversal accepts a focus when no other top display is supplied.
            val previousTop = if (entry.agent) Display.INVALID_DISPLAY else top
            changed = (entry.update.invoke(entry.display, mode, updateInputWindows, previousTop) == true) || changed
            val window = entry.currentFocus.get(entry.display)
            if (window != null) {
                val session = HookSupport.getFieldValue(window, "mSession")
                val pid = session?.let { HookSupport.getFieldValue(it, "mPid") } as? Int
                if (pid != null && focusedApps[pid] == null) {
                    focusedApps[pid] = HookSupport.getFieldValue(window, "mActivityRecord")
                }
            }
            if (!entry.agent && top == Display.INVALID_DISPLAY &&
                (window != null || entry.focusedApp.get(entry.display) != null)) {
                top = entry.id
            }
        }
        if (top == Display.INVALID_DISPLAY) top = Display.DEFAULT_DISPLAY
        val previousTop = topField.getInt(root)
        if (previousTop != top) {
            topField.setInt(root, top)
            try {
                focusRoutes.forEach { (receiver, method) -> method.invoke(receiver, top) }
            } catch (error: Exception) {
                // A partial publication must be retried even if fallback selects the previous display.
                topField.setInt(root, Display.INVALID_DISPLAY)
                throw error
            }
        }
        return changed
    }

    private data class DisplayEntry(
        val display: Any,
        val id: Int,
        val agent: Boolean,
        val update: Method,
        val currentFocus: Field,
        val focusedApp: Field,
    )

    companion object {
        /** Resolve the ROM layout before any focus mutation, so unsupported layouts use Android's path. */
        fun prepare(root: Any, agentDisplays: Set<Int>): LegacyVirtualDisplayFocus? {
            if (agentDisplays.isEmpty()) return null
            val integer = Int::class.javaPrimitiveType!!
            val top = HookSupport.findField(root.javaClass, "mTopFocusedDisplayId") ?: return null
            @Suppress("UNCHECKED_CAST")
            val apps = HookSupport.getFieldValue(root, "mTopFocusedAppByProcess") as? MutableMap<Int, Any?> ?: return null
            val children = HookSupport.getFieldValue(root, "mChildren") as? List<*> ?: return null
            val displays = children.asReversed().map { child ->
                val display = child ?: return null
                val id = HookSupport.invokeNoArgs(display, "getDisplayId") as? Int ?: return null
                DisplayEntry(
                    display, id, id in agentDisplays,
                    HookSupport.findMethod(display.javaClass, "updateFocusedWindowLocked", integer,
                        Boolean::class.javaPrimitiveType!!, integer) ?: return null,
                    HookSupport.findField(display.javaClass, "mCurrentFocus") ?: return null,
                    HookSupport.findField(display.javaClass, "mFocusedApp") ?: return null,
                )
            }.sortedBy { it.agent }
            if (displays.none { it.agent }) return null
            val wms = HookSupport.getFieldValue(root, "mWmService") ?: return null
            val routes = listOf(
                "mInputManager" to "setFocusedDisplay",
                "mPolicy" to "setTopFocusedDisplay",
                "mAccessibilityController" to "setFocusedDisplay",
            ).map { (field, method) ->
                val receiver = HookSupport.getFieldValue(wms, field) ?: return null
                receiver to (HookSupport.findMethod(receiver.javaClass, method, integer) ?: return null)
            }
            return LegacyVirtualDisplayFocus(root, top, apps, displays, routes)
        }
    }
}
