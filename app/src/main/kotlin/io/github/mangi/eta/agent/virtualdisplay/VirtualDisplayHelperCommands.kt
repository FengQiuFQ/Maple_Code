package io.github.mangi.eta.agent.virtualdisplay

import android.app.ActivityOptions
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONObject

/** Runs only inside the held display's privileged process. No operation accepts another display ID. */
internal object VirtualDisplayHelperCommands {
    fun execute(request: JSONObject, ownDisplayId: Int, userId: Int, move: (JSONObject) -> JSONObject): JSONObject {
        if (ownDisplayId <= 0 || request.optInt("display_id", -1) != ownDisplayId) return failed("DISPLAY_MISMATCH")
        return try {
            when (request.optString("action")) {
                "launch" -> launch(request, ownDisplayId, userId)
                "tap", "swipe" -> touch(request, ownDisplayId)
                "key" -> {
                    val code = request.optInt("key_code", -1)
                    if (code !in setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_PASTE)) {
                        return failed("SYSTEM_ACTION_REQUIRES_MAIN")
                    }
                    val now = SystemClock.uptimeMillis()
                    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0).apply { source = InputDevice.SOURCE_KEYBOARD }
                    val up = KeyEvent(now, now + 30, KeyEvent.ACTION_UP, code, 0).apply { source = InputDevice.SOURCE_KEYBOARD }
                    if (!inject(down, ownDisplayId, 1)) failed("INPUT_NOT_DISPATCHED")
                    else if (inject(up, ownDisplayId, 1) || inject(up, ownDisplayId, 1)) ok() else failed("ACTION_OUTCOME_UNKNOWN")
                }
                "move_to_main" -> move(request)
                else -> failed("UNKNOWN_ACTION")
            }
        } catch (error: Exception) {
            failed("ACTION_OUTCOME_UNKNOWN").put("error_type", (error.cause ?: error).javaClass.simpleName)
        }
    }

    private fun launch(request: JSONObject, displayId: Int, userId: Int): JSONObject {
        val intent = Intent.parseUri(request.getString("intent_uri"), 0).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val target = intent.component?.packageName ?: request.optString("target_package")
        if (target.isNotBlank() && inUseOnMain(service, target)) return failed("APP_IN_USE_ON_MAIN")
        val start = service.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterCount == 12 }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        val caller = if (Process.myUid() == 2000) "com.android.shell" else "android"
        val result = start.invoke(service, null, caller, null, intent, intent.type, null, null, 0, 0, null, options, userId) as Int
        return if (result >= 0) ok() else failed("ACTIVITY_START_FAILED").put("result", result)
    }

    private fun inUseOnMain(service: Any, packageName: String): Boolean {
        val getTasks = service.javaClass.methods.first { it.name == "getTasks" && it.parameterCount in setOf(1, 3, 4) }
        val raw = when (getTasks.parameterCount) {
            1 -> getTasks.invoke(service, 50)
            3 -> getTasks.invoke(service, 50, false, false)
            else -> getTasks.invoke(service, 50, false, false, android.view.Display.INVALID_DISPLAY)
        } as? List<*> ?: error("Task query returned no result")
        val main = raw.filterIsInstance<android.app.TaskInfo>().filter {
            android.app.TaskInfo::class.java.getField("displayId").getInt(it) == android.view.Display.DEFAULT_DISPLAY
        }
        return main.withIndex().any { (index, task) ->
            val visible = runCatching { android.app.TaskInfo::class.java.getField("isVisible").getBoolean(task) }.getOrDefault(index == 0)
            visible && (task.topActivity?.packageName == packageName || task.baseActivity?.packageName == packageName)
        }
    }

    private fun touch(request: JSONObject, displayId: Int): JSONObject {
        val x1 = request.getDouble("x").toFloat()
        val y1 = request.getDouble("y").toFloat()
        val swipe = request.optString("action") == "swipe"
        val x2 = if (swipe) request.getDouble("end_x").toFloat() else x1
        val y2 = if (swipe) request.getDouble("end_y").toFloat() else y1
        val duration = request.optInt("duration_ms", if (swipe) 320 else 55).coerceIn(1, 3_000)
        require(listOf(x1, y1, x2, y2).all { it.isFinite() && it >= 0 })
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float): Boolean {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            return try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                inject(event, displayId, 0)
            } finally { event.recycle() }
        }
        if (!send(MotionEvent.ACTION_DOWN, x1, y1)) return failed("INPUT_NOT_DISPATCHED")
        var ended = false
        try {
            val steps = (duration / 16).coerceAtLeast(1)
            for (step in 1 until steps) {
                SystemClock.sleep(16)
                val fraction = step.toFloat() / steps
                if (!send(MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * fraction, y1 + (y2 - y1) * fraction)) {
                    return failed("ACTION_OUTCOME_UNKNOWN")
                }
            }
            SystemClock.sleep((downTime + duration - SystemClock.uptimeMillis()).coerceAtLeast(0))
            ended = send(MotionEvent.ACTION_UP, x2, y2)
            return if (ended) ok() else failed("ACTION_OUTCOME_UNKNOWN")
        } finally {
            // End an incomplete stroke, without replaying a tap or dispatching it onto the main screen.
            if (!ended) send(MotionEvent.ACTION_CANCEL, x2, y2)
        }
    }

    private fun inject(event: InputEvent, displayId: Int, mode: Int): Boolean {
        org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Landroid/hardware/input/", "Landroid/view/")
        event.javaClass.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, displayId)
        val type = runCatching { Class.forName("android.hardware.input.InputManagerGlobal") }
            .getOrElse { Class.forName("android.hardware.input.InputManager") }
        val manager = type.getMethod("getInstance").invoke(null)
        return type.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType).invoke(manager, event, mode) as Boolean
    }

    private fun ok() = JSONObject().put("ok", true).put("method", "display_helper")
    private fun failed(code: String) = JSONObject().put("ok", false).put("code", code)
}
