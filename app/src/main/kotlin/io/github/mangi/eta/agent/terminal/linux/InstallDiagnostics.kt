package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import android.net.ConnectivityManager
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import okhttp3.Dns

/**
 * 安装过程的真实输出出口：下载尝试的地址与结果、执行的命令、命令的每一行输出都写到这里。
 * 命令输出在读取线程上回调，实现方自己保证线程安全；安装器只写不读，不从这里解析状态。
 */
internal fun interface InstallLogSink {
    fun line(text: String)

    companion object {
        val None = InstallLogSink { }
    }
}

/**
 * 安装失败的真实原因。安装器只记录事实（HTTP 状态、退出码与输出尾部、空间数字），
 * 由界面层按语言组织成一句话，避免安装器里出现写死的界面文案。
 */
internal sealed interface InstallFailure {
    data class Http(val status: Int, val url: String) : InstallFailure
    data class Network(val url: String, val error: String) : InstallFailure
    data class SizeMismatch(val url: String, val receivedBytes: Long, val expectedBytes: Long) : InstallFailure
    data class ChecksumMismatch(val url: String) : InstallFailure

    /** 所有下载源都失败；[last] 是最后一个源的原因，完整过程在安装日志里。 */
    data class AllSourcesFailed(val attempts: Int, val last: InstallFailure) : InstallFailure
    data class Exit(val code: Int, val outputTail: List<String>) : InstallFailure
    data class Timeout(val seconds: Long, val outputTail: List<String>) : InstallFailure
    data object StartFailed : InstallFailure
    data class NoSpace(val requiredBytes: Long, val availableBytes: Long) : InstallFailure

    /** 系统异常的原始信息（类型与消息），不做改写。 */
    data class Error(val message: String) : InstallFailure
}

internal fun Throwable.asInstallFailure(): InstallFailure.Error =
    InstallFailure.Error(listOfNotNull(javaClass.simpleName, message?.takeIf { it.isNotBlank() }).joinToString(": "))

/** 退出码 -1 表示进程没能启动、-2 表示超时被终止，与 [InstallerShellRunner] 的约定一致。 */
internal fun InstallerCommandResult.failure(timeoutSeconds: Long): InstallFailure = when (exitCode) {
    -1 -> InstallFailure.StartFailed
    -2 -> InstallFailure.Timeout(timeoutSeconds, outputTail())
    else -> InstallFailure.Exit(exitCode, outputTail())
}

internal fun InstallerCommandResult.outputTail(lines: Int = OUTPUT_TAIL_LINES): List<String> =
    output.lineSequence().map(String::trim).filter(String::isNotEmpty).toList().takeLast(lines)

private const val OUTPUT_TAIL_LINES = 4

/** 命令输出进日志前的清洗：去掉终端控制序列与不可见字符，过长的行截断，保证日志可读、可复制。 */
internal object InstallOutputText {
    private const val MAX_LINE_CHARS = 400
    private val ansiSequence = Regex("\u001B\\[[0-?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)?|\u001B[@-Z\\\\-_]")

    fun sanitize(raw: String): String {
        val withoutEscapes = ansiSequence.replace(raw, "")
        val visible = buildString(withoutEscapes.length) {
            withoutEscapes.forEach { char ->
                when {
                    char == '\t' -> append("    ")
                    char.isISOControl() -> Unit
                    else -> append(char)
                }
            }
        }.trimEnd()
        return if (visible.length > MAX_LINE_CHARS) visible.take(MAX_LINE_CHARS) + " …" else visible
    }
}

/**
 * GitHub Release 的下载前缀；首个镜像后立即尝试官方地址，其他镜像留作兜底。
 * 前缀只改变传输路径，大小与 SHA-256 仍按制品清单校验。
 */
internal object GithubReleaseMirrors {
    val PREFIXES = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/",
        "https://gh.llkk.cc/",
    )

    fun candidates(officialUrl: String): List<String> = PREFIXES.map { prefix -> prefix + officialUrl }
}

/** 使用当前 Android 网络的 DNS，切换 Wi-Fi、移动网络或 VPN 后不继续沿用旧网络解析。 */
internal class ActiveNetworkInstallerDns(context: Context) : Dns {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = try {
            connectivity?.activeNetwork?.getAllByName(hostname)?.toList()
        } catch (_: SecurityException) {
            null
        } catch (_: UnknownHostException) {
            null
        }
        return addresses?.takeIf { it.isNotEmpty() } ?: Dns.SYSTEM.lookup(hostname)
    }
}

/**
 * 系统代理指向本机端口（代理应用常见的做法）时，代理应用退出后端口无人监听，
 * 所有请求都会以“连接被拒绝”失败。这里在本机代理之后补一条直连路线：
 * 代理能连上仍然走代理，只有连不上时 OkHttp 才会换到直连，不改变正常代理的行为。
 */
internal class LoopbackProxyFallbackSelector(
    private val delegate: ProxySelector?,
) : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> {
        val selected = runCatching { delegate?.select(uri) }.getOrNull().orEmpty()
        if (selected.isEmpty()) return listOf(Proxy.NO_PROXY)
        val needsDirectFallback = selected.any(::isLoopbackProxy) && selected.none { it.type() == Proxy.Type.DIRECT }
        return if (needsDirectFallback) selected + Proxy.NO_PROXY else selected
    }

    override fun connectFailed(uri: URI?, address: SocketAddress?, failure: IOException?) {
        runCatching { delegate?.connectFailed(uri, address, failure) }
    }

    internal companion object {
        fun isLoopbackProxy(proxy: Proxy): Boolean {
            if (proxy.type() == Proxy.Type.DIRECT) return false
            val address = proxy.address() as? InetSocketAddress ?: return false
            val host = address.hostString.orEmpty().lowercase()
            return host == "localhost" || host == "::1" || host == "0:0:0:0:0:0:0:1" ||
                host.startsWith("127.") || address.address?.isLoopbackAddress == true
        }
    }
}
