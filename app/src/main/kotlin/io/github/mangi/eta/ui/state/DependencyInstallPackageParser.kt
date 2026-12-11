package io.github.mangi.eta.ui.state

import kotlin.math.roundToLong

/**
 * 包管理器输出里读出的当前活动：正在处理的软件包、计数（有则大于 0），以及 apt 的下载字节。
 */
internal data class PackageActivity(
    val name: String?,
    val index: Int,
    val total: Int,
    val fetchedBytes: Long,
    val plannedBytes: Long,
)

/**
 * 逐行读取 apk / apt-get / dpkg 的真实输出，跟踪当前软件包与进度；不认识的行返回 null。
 *
 * - apk：`(3/12) Installing curl (8.23.0-r0)` 给出包名与计数。
 * - apt：`N upgraded, M newly installed` 给出总数，`Need to get X of archives` 给出要下载的字节，
 *   `Get:… pkg arch ver [size]` 累加已下载字节，`Unpacking pkg`、`Setting up pkg` 给出当前包，
 *   每个 `Setting up` 计一次完成。
 *
 * 输出在读取线程逐行到达，方法加锁。
 */
internal class PackageManagerProgressTracker {
    private var name: String? = null
    private var index = 0
    private var total = 0
    private var aptConfigured = 0
    private var fetchedBytes = 0L
    private var plannedBytes = 0L

    @Synchronized
    fun consume(line: String): PackageActivity? {
        val text = line.trim()
        if (text.isEmpty()) return null
        APK_STEP.find(text)?.let { match ->
            index = match.groupValues[1].toInt()
            total = match.groupValues[2].toInt()
            name = match.groupValues[3]
            return snapshot()
        }
        APT_COUNTS.find(text)?.let { match ->
            total = match.groupValues[1].toInt() + match.groupValues[2].toInt()
            aptConfigured = 0
            index = 0
            return snapshot()
        }
        APT_NEED.find(text)?.let { match ->
            plannedBytes = parseAptSize(match.groupValues[1], match.groupValues[2]) ?: 0L
            fetchedBytes = 0L
            return snapshot()
        }
        APT_GET.find(text)?.let { match ->
            name = match.groupValues[1].substringBefore(':')
            parseAptSize(match.groupValues[2], match.groupValues[3])?.let { fetchedBytes += it }
            return snapshot()
        }
        APT_UNPACK.find(text)?.let { match ->
            name = match.groupValues[1].substringBefore(':')
            return snapshot()
        }
        APT_SETUP.find(text)?.let { match ->
            name = match.groupValues[1].substringBefore(':')
            if (total > 0) {
                aptConfigured += 1
                index = minOf(aptConfigured, total)
            }
            return snapshot()
        }
        return null
    }

    private fun snapshot() = PackageActivity(
        name = name,
        index = index,
        total = total,
        fetchedBytes = if (plannedBytes > 0L) minOf(fetchedBytes, plannedBytes) else fetchedBytes,
        plannedBytes = plannedBytes,
    )

    internal companion object {
        private val APK_STEP =
            Regex("""^\(\s*(\d+)/(\d+)\)\s+(?:Installing|Upgrading|Downgrading|Reinstalling|Replacing)\s+(\S+)""")
        private val APT_COUNTS = Regex("""^(\d+) upgraded, (\d+) newly installed""")
        private val APT_NEED = Regex("""^Need to get ([0-9.,]+) (B|kB|MB|GB)""")
        private val APT_GET =
            Regex("""^Get:\d+\s+\S+\s+\S+\s+\S+\s+(\S+)\s+\S+\s+\S+\s+\[([0-9.,]+) (B|kB|MB|GB)]""")
        private val APT_UNPACK = Regex("""^Unpacking (\S+)""")
        private val APT_SETUP = Regex("""^Setting up (\S+)""")

        /** apt 在 C 语言环境下用千位逗号与小数点、SI 单位（kB = 1000 B）。 */
        fun parseAptSize(number: String, unit: String): Long? {
            val value = number.replace(",", "").toDoubleOrNull() ?: return null
            val multiplier = when (unit) {
                "B" -> 1.0
                "kB" -> 1_000.0
                "MB" -> 1_000_000.0
                "GB" -> 1_000_000_000.0
                else -> return null
            }
            return (value * multiplier).roundToLong()
        }
    }
}
