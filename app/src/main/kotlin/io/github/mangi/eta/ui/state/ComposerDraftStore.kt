package io.github.mangi.eta.ui.state

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

/**
 * 聊天输入框的草稿。草稿跟随输入框而不是某个会话：在一个会话里打的字，切到别的会话或新建会话后仍在；
 * 写入本地，进程被结束后重新打开也能恢复。发送后输入框清空，草稿随之清空。
 *
 * 内存里始终是最新值；连续输入在 [WRITE_DELAY_MS] 内合并成一次写盘，离开前台时 [flush] 立即落盘。
 * 编辑历史消息时输入框里是那条消息的内容，调用方不写入草稿，退出编辑后从这里恢复。
 */
internal object ComposerDraftStore {
    private const val FILE = "maple_composer_draft"
    private const val KEY_TEXT = "text"
    private const val WRITE_DELAY_MS = 400L

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var cached: String = ""

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val writeTask = Runnable { flush() }

    /** 进程启动时调用：SharedPreferences 在后台线程开始读取，界面第一次取草稿时通常已读完。 */
    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val stored = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            cached = stored.getString(KEY_TEXT, null).orEmpty()
            prefs = stored
        }
    }

    fun text(context: Context): String {
        init(context)
        return cached
    }

    /** 在主线程调用；与当前值相同时不写盘。 */
    fun update(context: Context, text: String) {
        init(context)
        if (text == cached) return
        cached = text
        handler.removeCallbacks(writeTask)
        handler.postDelayed(writeTask, WRITE_DELAY_MS)
    }

    /** 立即写盘：应用进入后台或输入框离开组合时调用。 */
    fun flush() {
        handler.removeCallbacks(writeTask)
        val stored = prefs ?: return
        val value = cached
        if (stored.getString(KEY_TEXT, null).orEmpty() == value) return
        stored.edit().apply {
            if (value.isEmpty()) remove(KEY_TEXT) else putString(KEY_TEXT, value)
        }.apply()
    }
}
