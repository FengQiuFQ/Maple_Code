package io.github.mangi.eta.data.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * 把分享内容写到缓存目录（FileProvider 已暴露的 `shared_images/`）并交给系统分享面板。
 * 每次分享前清掉上一次留下的文件，缓存里只保留最近一次分享的内容。
 */
object ShareFileExporter {
    private const val DIRECTORY = "shared_images/maple_share"

    fun writeFile(context: Context, fileName: String, bytes: ByteArray): File {
        val dir = File(context.cacheDir, DIRECTORY)
        dir.listFiles()?.forEach { it.delete() }
        check(dir.isDirectory || dir.mkdirs()) { dir.absolutePath }
        val target = File(dir, sanitize(fileName))
        target.writeBytes(bytes)
        return target
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val appContext = context.applicationContext
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shareText(context: Context, text: String, subject: String, chooserTitle: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 文件名只保留字母、数字、汉字与少量符号，避免路径穿越与系统不接受的字符。 */
    internal fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trim().trimStart('.')
        return cleaned.take(120).ifBlank { "share" }
    }
}
