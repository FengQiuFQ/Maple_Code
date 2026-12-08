package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.runOneShotShell
import io.github.mangi.eta.agent.terminal.shellQuote
import io.github.mangi.eta.agent.terminal.terminalEnvironment
import java.io.File

/**
 * 文件检查器后端：识别文件类型，列出 ZIP／APK／JAR 条目并解出单个条目到工作区，
 * 用 aapt／apktool／baksmali／dexdump／readelf 等 Linux 工具查看 Android 资源、二进制 XML、DEX 与 ELF。
 *
 * 所有命令都在所选 Linux 环境里执行（免 Root 走 PRoot，Root 走 chroot），路径一律是环境内路径并经引用。
 * 工具缺失时脚本以 [EXIT_MISSING_TOOL] 退出、在 stderr 写出工具名，界面据此给出安装入口。
 */
internal object LinuxFileInspector {
    const val MAX_OUTPUT_BYTES = 256 * 1024
    const val EXIT_MISSING_TOOL = 120
    const val EXTRACT_ROOT = TerminalRuntime.LINUX_WORKSPACE_PATH + "/extracted"
    private const val EXIT_NOT_FILE = 41
    private const val EXIT_UNREADABLE = 42
    private const val DETECT_TIMEOUT_SECONDS = 20L
    private const val VIEW_TIMEOUT_SECONDS = 180L
    private const val STDERR_TAIL_CHARS = 2_000

    enum class Kind { APK, JAR, ZIP, DEX, ELF, BINARY_XML, RESOURCE_TABLE, TEXT, OTHER }

    enum class View { ENTRIES, MANIFEST, RESOURCES, DEX_CLASSES, DEX_HEADER, SIGNATURE, ELF, XML_TREE, HEX }

    /** 能补齐缺失工具的安装目标，按优先顺序；界面挑第一个在当前发行版可用的。 */
    enum class ToolGroup { ANDROID_BUILD, APK_ANALYSIS, NATIVE_TOOLS }

    data class Detection(
        val kind: Kind,
        val sizeBytes: Long,
        val description: String,
    ) {
        val views: List<View> get() = viewsFor(kind)
    }

    data class ArchiveEntry(val name: String, val sizeBytes: Long, val modified: String) {
        val isDirectory: Boolean get() = name.endsWith("/")
    }

    sealed interface Outcome<out T> {
        data class Success<T>(val value: T, val truncated: Boolean = false) : Outcome<T>
        data class MissingTool(val tools: List<String>, val groups: List<ToolGroup>) : Outcome<Nothing>
        data object NotInstalled : Outcome<Nothing>
        data object NotFile : Outcome<Nothing>
        data object Unreadable : Outcome<Nothing>
        data object TimedOut : Outcome<Nothing>

        /** [message] 是命令自己的 stderr（或 stdout）末尾；为空时界面写本地化的“命令失败”。 */
        data class Failed(val message: String) : Outcome<Nothing>
    }

    /** 检查器对一个 Linux 环境的定位：发行版与对应 rootfs。 */
    data class Environment(val distribution: LinuxDistribution, val rootfs: File)

    fun viewsFor(kind: Kind): List<View> = when (kind) {
        Kind.APK -> listOf(View.ENTRIES, View.MANIFEST, View.RESOURCES, View.DEX_CLASSES, View.SIGNATURE, View.HEX)
        Kind.JAR -> listOf(View.ENTRIES, View.SIGNATURE, View.HEX)
        Kind.ZIP -> listOf(View.ENTRIES, View.HEX)
        Kind.DEX -> listOf(View.DEX_CLASSES, View.DEX_HEADER, View.HEX)
        Kind.ELF -> listOf(View.ELF, View.HEX)
        Kind.BINARY_XML -> listOf(View.XML_TREE, View.HEX)
        Kind.RESOURCE_TABLE -> listOf(View.RESOURCES, View.HEX)
        Kind.TEXT, Kind.OTHER -> listOf(View.HEX)
    }

    /** 每个视图缺工具时可安装的目标，按优先顺序。 */
    fun toolGroupsFor(view: View, kind: Kind): List<ToolGroup> = when (view) {
        View.ENTRIES, View.HEX -> emptyList()
        View.MANIFEST, View.DEX_CLASSES, View.SIGNATURE -> listOf(ToolGroup.ANDROID_BUILD, ToolGroup.APK_ANALYSIS)
        View.RESOURCES -> if (kind == Kind.RESOURCE_TABLE) {
            listOf(ToolGroup.ANDROID_BUILD)
        } else {
            listOf(ToolGroup.ANDROID_BUILD, ToolGroup.APK_ANALYSIS)
        }
        View.DEX_HEADER, View.XML_TREE -> listOf(ToolGroup.ANDROID_BUILD)
        View.ELF -> listOf(ToolGroup.NATIVE_TOOLS)
    }

    /** 词法归一化环境内绝对路径；相对路径、`..` 越过根、含 NUL 或换行时返回 null。 */
    fun normalizePath(path: String): String? {
        val trimmed = path.trim()
        if (!trimmed.startsWith("/") || '\u0000' in trimmed || '\n' in trimmed || '\r' in trimmed) return null
        val segments = mutableListOf<String>()
        trimmed.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
                else -> segments += segment
            }
        }
        return "/" + segments.joinToString("/")
    }

    fun detect(supervisor: ShellProcessSupervisor, environment: Environment, path: String): Outcome<Detection> {
        val normalized = normalizePath(path) ?: return Outcome.NotFile
        return run(supervisor, environment, detectScript(normalized), DETECT_TIMEOUT_SECONDS, emptyList())
            .then { output, _ -> parseDetection(normalized, output)?.let { Outcome.Success(it) } ?: Outcome.Failed("") }
    }

    fun view(
        supervisor: ShellProcessSupervisor,
        environment: Environment,
        path: String,
        kind: Kind,
        view: View,
    ): Outcome<String> {
        val normalized = normalizePath(path) ?: return Outcome.NotFile
        return run(supervisor, environment, viewScript(view, kind, normalized), VIEW_TIMEOUT_SECONDS, toolGroupsFor(view, kind))
    }

    fun listArchive(supervisor: ShellProcessSupervisor, environment: Environment, path: String): Outcome<List<ArchiveEntry>> {
        val normalized = normalizePath(path) ?: return Outcome.NotFile
        return run(supervisor, environment, viewScript(View.ENTRIES, Kind.ZIP, normalized), VIEW_TIMEOUT_SECONDS, emptyList())
            .then { output, truncated -> Outcome.Success(parseUnzipListing(output), truncated) }
    }

    /** 解出单个条目到 `/workspace/extracted/<归档名>/`，成功时返回解出文件在环境内的路径。 */
    fun extractEntry(
        supervisor: ShellProcessSupervisor,
        environment: Environment,
        archivePath: String,
        entry: String,
    ): Outcome<String> {
        val normalized = normalizePath(archivePath) ?: return Outcome.NotFile
        if (entry.isBlank() || entry.endsWith("/") || '\u0000' in entry || '\n' in entry) return Outcome.NotFile
        val destination = extractDestination(normalized)
        val target = normalizePath("$destination/$entry") ?: return Outcome.NotFile
        // unzip 会去掉条目里的 ../；这里再确认目标留在目标目录之内。
        if (!target.startsWith("$destination/")) return Outcome.NotFile
        return run(supervisor, environment, extractScript(normalized, entry, destination, target), VIEW_TIMEOUT_SECONDS, emptyList())
            .then { _, _ -> Outcome.Success(target) }
    }

    private inline fun <A, B> Outcome<A>.then(transform: (A, Boolean) -> Outcome<B>): Outcome<B> = when (this) {
        is Outcome.Success -> transform(value, truncated)
        is Outcome.MissingTool -> this
        Outcome.NotInstalled -> Outcome.NotInstalled
        Outcome.NotFile -> Outcome.NotFile
        Outcome.Unreadable -> Outcome.Unreadable
        Outcome.TimedOut -> Outcome.TimedOut
        is Outcome.Failed -> this
    }

    internal fun extractDestination(archivePath: String): String {
        val base = archivePath.substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.')
            .ifBlank { "archive" }
            .take(96)
        return "$EXTRACT_ROOT/$base"
    }

    private fun run(
        supervisor: ShellProcessSupervisor,
        environment: Environment,
        script: String,
        timeoutSeconds: Long,
        groups: List<ToolGroup>,
    ): Outcome<String> {
        val rootfsPath = environment.rootfs.absolutePath
        if (!LinuxEnvironmentPaths.rootfsReady(rootfsPath)) return Outcome.NotInstalled
        val terminalEnvironment = environment.distribution.terminalEnvironment
        val result = runOneShotShell(
            processSupervisor = supervisor,
            identity = TerminalRuntime.defaultIdentity(terminalEnvironment, rootfsPath),
            command = script,
            timeoutSeconds = timeoutSeconds,
            environment = terminalEnvironment,
            linuxRootfsPath = rootfsPath,
            linuxSharedMounts = SharedFolderMounts.current(),
            maxOutputBytes = MAX_OUTPUT_BYTES,
        )
        val stdout = result.output.decodeToString()
        val stderr = result.stderr.decodeToString()
        return when (result.exitCode) {
            0 -> Outcome.Success(stdout, result.outputTruncated)
            EXIT_NOT_FILE -> Outcome.NotFile
            EXIT_UNREADABLE -> Outcome.Unreadable
            EXIT_MISSING_TOOL -> Outcome.MissingTool(
                tools = stderr.trim().split(Regex("\\s+")).filter { it.matches(TOOL_NAME) }.distinct(),
                groups = groups,
            )
            -2 -> Outcome.TimedOut
            // 进程没能启动或被取消（负值）时没有命令自己的输出，交给界面写本地化原因。
            else -> Outcome.Failed(if (result.exitCode < 0) "" else tail(stderr.ifBlank { stdout }))
        }
    }

    private fun tail(text: String): String {
        val trimmed = text.trim()
        return if (trimmed.length <= STDERR_TAIL_CHARS) trimmed else "…" + trimmed.takeLast(STDERR_TAIL_CHARS)
    }

    private val TOOL_NAME = Regex("[A-Za-z0-9._+-]{1,40}")

    // ---- 脚本 ----

    private fun fileGuard(quoted: String): String = """
        if [ ! -f $quoted ]; then exit $EXIT_NOT_FILE; fi
        if [ ! -r $quoted ]; then exit $EXIT_UNREADABLE; fi
    """.trimIndent()

    internal fun detectScript(path: String): String {
        val f = shellQuote(path)
        return fileGuard(f) + "\n" + """
            maple_size=${'$'}(wc -c < $f 2>/dev/null | tr -d ' ')
            maple_magic=${'$'}(head -c 8 $f | od -An -tx1 | tr -d ' \n')
            maple_desc=''
            if command -v file >/dev/null 2>&1; then maple_desc=${'$'}(file -b $f 2>/dev/null | head -n 1); fi
            printf 'size=%s\nmagic=%s\ndesc=%s\n' "${'$'}maple_size" "${'$'}maple_magic" "${'$'}maple_desc"
        """.trimIndent()
    }

    internal fun parseDetection(path: String, output: String): Detection? {
        val fields = output.lineSequence()
            .mapNotNull { line -> line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) } }
            .toMap()
        val size = fields["size"]?.trim()?.toLongOrNull() ?: return null
        val magic = fields["magic"]?.trim()?.lowercase().orEmpty()
        val description = fields["desc"]?.trim().orEmpty()
        return Detection(kind = classify(path, magic, description), sizeBytes = size, description = description)
    }

    internal fun classify(path: String, magicHex: String, description: String): Kind {
        val extension = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when {
            magicHex.startsWith("504b0304") || magicHex.startsWith("504b0506") || magicHex.startsWith("504b0708") -> when (extension) {
                // 只有单个 APK 的根目录里有二进制清单与签名；.apks、.xapk、.aab、.aar 是装着其他文件的普通 ZIP。
                "apk" -> Kind.APK
                "jar" -> Kind.JAR
                else -> Kind.ZIP
            }
            magicHex.startsWith("6465780a") -> Kind.DEX
            magicHex.startsWith("7f454c46") -> Kind.ELF
            magicHex.startsWith("03000800") -> Kind.BINARY_XML
            magicHex.startsWith("02000c00") -> Kind.RESOURCE_TABLE
            description.contains("text", ignoreCase = true) || magicHex.isEmpty() -> Kind.TEXT
            else -> Kind.OTHER
        }
    }

    private fun missing(vararg tools: String): String = "echo ${tools.joinToString(" ")} >&2; exit $EXIT_MISSING_TOOL"

    private val TEMP_DIR = "maple_tmp=\$(mktemp -d) || exit 1; trap 'rm -rf \"\$maple_tmp\"' EXIT"

    internal fun viewScript(view: View, kind: Kind, path: String): String {
        val f = shellQuote(path)
        val body = when (view) {
            View.ENTRIES -> """
                command -v unzip >/dev/null 2>&1 || { ${missing("unzip")}; }
                unzip -l $f
            """.trimIndent()
            View.MANIFEST -> """
                if command -v aapt2 >/dev/null 2>&1; then
                  aapt2 dump xmltree --file AndroidManifest.xml $f
                elif command -v aapt >/dev/null 2>&1; then
                  aapt dump xmltree $f AndroidManifest.xml
                elif command -v apktool >/dev/null 2>&1; then
                  $TEMP_DIR
                  apktool d -f -s -o "${'$'}maple_tmp/out" $f >&2 || exit ${'$'}?
                  cat "${'$'}maple_tmp/out/AndroidManifest.xml"
                else
                  ${missing("aapt", "apktool")}
                fi
            """.trimIndent()
            View.RESOURCES -> if (kind == Kind.RESOURCE_TABLE) {
                """
                    $TEMP_DIR
                    command -v zip >/dev/null 2>&1 || { ${missing("zip")}; }
                    cp $f "${'$'}maple_tmp/resources.arsc" || exit 1
                    ( cd "${'$'}maple_tmp" && zip -q -X table.apk resources.arsc ) || exit 1
                    if command -v aapt2 >/dev/null 2>&1; then
                      aapt2 dump resources "${'$'}maple_tmp/table.apk"
                    elif command -v aapt >/dev/null 2>&1; then
                      aapt dump --values resources "${'$'}maple_tmp/table.apk"
                    else
                      ${missing("aapt")}
                    fi
                """.trimIndent()
            } else {
                """
                    if command -v aapt2 >/dev/null 2>&1; then
                      aapt2 dump resources $f
                    elif command -v aapt >/dev/null 2>&1; then
                      aapt dump --values resources $f
                    elif command -v apktool >/dev/null 2>&1; then
                      $TEMP_DIR
                      apktool d -f -s -o "${'$'}maple_tmp/out" $f >&2 || exit ${'$'}?
                      cd "${'$'}maple_tmp/out" || exit 1
                      cat apktool.yml
                      echo
                      if [ -f res/values/public.xml ]; then cat res/values/public.xml; echo; fi
                      find res -type f | sort
                    else
                      ${missing("aapt", "apktool")}
                    fi
                """.trimIndent()
            }
            View.DEX_CLASSES -> if (kind == Kind.APK) {
                """
                    if command -v baksmali >/dev/null 2>&1; then
                      maple_dexes=${'$'}(baksmali list dex $f) || exit ${'$'}?
                      for maple_dex in ${'$'}maple_dexes; do
                        echo "# ${'$'}maple_dex"
                        baksmali list classes $f/"${'$'}maple_dex" || exit ${'$'}?
                      done
                    elif command -v dexdump >/dev/null 2>&1; then
                      dexdump $f | sed -n "s/^  Class descriptor  : '\(.*\)'${'$'}/\1/p"
                    else
                      ${missing("baksmali", "dexdump")}
                    fi
                """.trimIndent()
            } else {
                """
                    if command -v baksmali >/dev/null 2>&1; then
                      baksmali list classes $f
                    elif command -v dexdump >/dev/null 2>&1; then
                      dexdump $f | sed -n "s/^  Class descriptor  : '\(.*\)'${'$'}/\1/p"
                    else
                      ${missing("baksmali", "dexdump")}
                    fi
                """.trimIndent()
            }
            View.DEX_HEADER -> """
                command -v dexdump >/dev/null 2>&1 || { ${missing("dexdump")}; }
                dexdump -f $f | sed -n '1,/^Class #0/p'
            """.trimIndent()
            View.SIGNATURE -> """
                if command -v apksigner >/dev/null 2>&1; then
                  apksigner verify --verbose --print-certs $f
                elif command -v keytool >/dev/null 2>&1; then
                  keytool -printcert -jarfile $f
                else
                  ${missing("apksigner", "keytool")}
                fi
            """.trimIndent()
            View.ELF -> """
                if command -v file >/dev/null 2>&1; then file -b $f; echo; fi
                if command -v readelf >/dev/null 2>&1; then
                  readelf -h -S -d -W $f
                elif command -v llvm-readelf >/dev/null 2>&1; then
                  llvm-readelf -h -S -d -W $f
                else
                  ${missing("readelf")}
                fi
            """.trimIndent()
            View.XML_TREE -> """
                $TEMP_DIR
                command -v zip >/dev/null 2>&1 || { ${missing("zip")}; }
                cp $f "${'$'}maple_tmp/document.xml" || exit 1
                ( cd "${'$'}maple_tmp" && zip -q -X document.apk document.xml ) || exit 1
                if command -v aapt2 >/dev/null 2>&1; then
                  aapt2 dump xmltree --file document.xml "${'$'}maple_tmp/document.apk"
                elif command -v aapt >/dev/null 2>&1; then
                  aapt dump xmltree "${'$'}maple_tmp/document.apk" document.xml
                else
                  ${missing("aapt")}
                fi
            """.trimIndent()
            View.HEX -> """
                od -A x -t x1z -v -N 4096 $f 2>/dev/null || od -A x -t x1 -v -N 4096 $f
            """.trimIndent()
        }
        return fileGuard(f) + "\n" + body
    }

    /**
     * unzip 的条目参数是通配模式：把 `[`、`*`、`?` 转成只匹配自身的字符类，
     * 开头的 `-` 也包进字符类，避免被当成选项。
     */
    internal fun unzipLiteralPattern(entry: String): String {
        val builder = StringBuilder(entry.length + 8)
        entry.forEachIndexed { index, char ->
            when {
                char == '[' || char == '*' || char == '?' -> builder.append('[').append(char).append(']')
                char == '-' && index == 0 -> builder.append("[-]")
                else -> builder.append(char)
            }
        }
        return builder.toString()
    }

    internal fun extractScript(archive: String, entry: String, destination: String, target: String): String {
        val f = shellQuote(archive)
        return fileGuard(f) + "\n" + """
            command -v unzip >/dev/null 2>&1 || { ${missing("unzip")}; }
            mkdir -p ${shellQuote(destination)} || exit 1
            unzip -o -q $f ${shellQuote(unzipLiteralPattern(entry))} -d ${shellQuote(destination)} || exit ${'$'}?
            [ -f ${shellQuote(target)} ] || { echo "entry not extracted" >&2; exit 1; }
        """.trimIndent()
    }

    /**
     * 解析 `unzip -l` 输出（Info-ZIP 与 BusyBox 同格式）：
     * 表头横线与表尾横线之间，每行是“长度 日期 时间 名称”，名称可含空格。
     */
    internal fun parseUnzipListing(output: String): List<ArchiveEntry> {
        val entries = mutableListOf<ArchiveEntry>()
        var inTable = false
        output.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("---")) {
                if (inTable) return entries
                inTable = true
                return@forEach
            }
            if (!inTable) return@forEach
            val match = LISTING_ROW.matchEntire(line) ?: return@forEach
            val (length, date, time, name) = match.destructured
            entries += ArchiveEntry(name = name, sizeBytes = length.toLongOrNull() ?: 0L, modified = "$date $time")
        }
        return entries
    }

    private val LISTING_ROW = Regex("""^\s*(\d+)\s+(\S+)\s+(\S+)\s{2,}(.+)$""")
}
