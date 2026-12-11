package io.github.mangi.eta.agent.root

import io.github.mangi.eta.core.MapleBrand

/** 能安装模块的 Root 管理器；顺序即检测优先级。 */
internal enum class RootManagerKind(val binaryName: String, val displayName: String) {
    MAGISK("magisk", "Magisk"),
    KERNELSU("ksud", "KernelSU"),
    APATCH("apd", "APatch"),
}

/** 探测到的 Root 管理器。[metamodule] 只对 KernelSU 有意义：当前启用的元模块 id，没有找到时为 null。 */
internal data class RootManagerInfo(
    val kind: RootManagerKind,
    val binary: String,
    val version: String,
    val metamodule: String?,
    /** 内核 /proc/filesystems 是否列出 overlay。 */
    val kernelOverlay: Boolean = false,
) {
    /** KernelSU 由元模块负责挂载模块里的 system 目录；没有找到元模块时如实报告，不推测。 */
    val needsMetamodule: Boolean get() = kind == RootManagerKind.KERNELSU && metamodule == null

    fun installCommand(zipPath: String): String = when (kind) {
        RootManagerKind.MAGISK ->
            "${SystemizerModule.quote(binary)} --install-module ${SystemizerModule.quote(zipPath)}"
        RootManagerKind.KERNELSU, RootManagerKind.APATCH ->
            "${SystemizerModule.quote(binary)} module install ${SystemizerModule.quote(zipPath)}"
    }
}

/** 模块在 /data/adb 下的状态。 */
internal enum class SystemizerModuleState {
    /** 没有这个模块。 */
    NONE,

    /** 已安装、等待重启生效。 */
    PENDING_INSTALL,

    /** 模块目录已在生效位置。 */
    INSTALLED,

    /** 模块被管理器停用。 */
    DISABLED,

    /** 已标记移除，重启后删除。 */
    PENDING_REMOVAL,
}

/** 一次 Root 探测的解析结果。 */
internal data class SystemizerProbe(
    val manager: RootManagerInfo?,
    val moduleState: SystemizerModuleState,
)

/**
 * 系统应用转换模块的纯逻辑：模块标识、module.prop、privapp 权限白名单、安装脚本与探测输出解析。
 * 不访问 Android API，便于单元测试。
 */
internal object SystemizerModule {
    const val MODULE_ID_PREFIX = "maple_systemizer_"

    /** Root 侧的工作目录：安装脚本、日志与退出码都放在这里，避免在 App 私有目录里留下 Root 属主的文件。 */
    const val ROOT_WORK_DIR = "/data/local/tmp/maple_systemizer"

    private const val MODULES_DIR = "/data/adb/modules"
    private const val MODULES_UPDATE_DIR = "/data/adb/modules_update"

    fun moduleId(packageName: String): String =
        MODULE_ID_PREFIX + packageName.map { if (it.isAsciiLetterOrDigit()) it else '_' }.joinToString("")

    /** priv-app 下的目录名与 APK 名：由包名决定，避免与系统已有目录重名。 */
    fun appDirectoryName(packageName: String): String =
        packageName.map { if (it.isAsciiLetterOrDigit()) it else '_' }.joinToString("")

    fun apkEntry(packageName: String): String {
        val name = appDirectoryName(packageName)
        return "system/priv-app/$name/$name.apk"
    }

    fun splitEntry(packageName: String, splitFileName: String): String =
        "system/priv-app/${appDirectoryName(packageName)}/${safeFileName(splitFileName)}"

    fun nativeLibraryEntry(packageName: String, isa: String, libraryFileName: String): String =
        "system/priv-app/${appDirectoryName(packageName)}/lib/${safeFileName(isa)}/${safeFileName(libraryFileName)}"

    fun permissionsEntry(packageName: String): String =
        "system/etc/permissions/privapp-permissions-${appDirectoryName(packageName)}.xml"

    fun moduleProp(
        packageName: String,
        label: String,
        versionName: String?,
        versionCode: Long,
    ): String = buildString {
        val safeLabel = singleLine(label).ifBlank { packageName }
        append("id=").append(moduleId(packageName)).append('\n')
        append("name=").append(safeLabel).append(" · system app\n")
        append("version=").append(singleLine(versionName.orEmpty()).ifBlank { versionCode.toString() }).append('\n')
        append("versionCode=").append(versionCode.coerceAtLeast(1)).append('\n')
        append("author=").append(MapleBrand.APP_NAME).append('\n')
        append("description=Installs ").append(safeLabel).append(" (").append(packageName)
            .append(") as a privileged system app. Built by ").append(MapleBrand.APP_NAME).append(".\n")
    }

    /** privapp-permissions 白名单：只列出应用实际申请的 signature|privileged 权限。 */
    fun privappPermissionsXml(packageName: String, permissions: Collection<String>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<permissions>\n")
        append("    <privapp-permissions package=\"").append(xmlEscape(packageName)).append("\">\n")
        permissions.distinct().sorted().forEach { permission ->
            append("        <permission name=\"").append(xmlEscape(permission)).append("\"/>\n")
        }
        append("    </privapp-permissions>\n")
        append("</permissions>\n")
    }

    /** Magisk 模块模板的标准安装入口；KernelSU 与 APatch 使用自己的安装器，会忽略它。 */
    val UPDATE_BINARY: String = """
        #!/sbin/sh

        umask 022

        ui_print() { echo "${'$'}1"; }

        require_new_magisk() {
          ui_print "Magisk v20.4+ is required"
          exit 1
        }

        OUTFD=${'$'}2
        ZIPFILE=${'$'}3

        mount /data 2>/dev/null

        [ -f /data/adb/magisk/util_functions.sh ] || require_new_magisk
        . /data/adb/magisk/util_functions.sh
        [ ${'$'}MAGISK_VER_CODE -lt 20400 ] && require_new_magisk

        install_module
        exit 0
    """.trimIndent() + "\n"

    const val UPDATER_SCRIPT = "#MAGISK\n"

    /**
     * 探测 Root 管理器与模块状态的固定脚本。每行输出 `key=value`：
     * - `bin.<name>=<path>` 找到的管理器可执行文件
     * - `ver.<name>=<text>` 版本输出首行
     * - `metamodule=<id>` 已启用的 KernelSU 元模块
     * - `module.<flag>=1` 目标模块的目录与标记
     */
    fun probeScript(moduleId: String): String {
        val module = quote("$MODULES_DIR/$moduleId")
        val update = quote("$MODULES_UPDATE_DIR/$moduleId")
        return buildString {
            append("pick() { n=\"\$1\"; shift; p=\$(command -v \"\$n\" 2>/dev/null); ")
            append("case \"\$p\" in /*) echo \"\$p\"; return 0;; esac; ")
            append("for c in \"\$@\"; do [ -x \"\$c\" ] && { echo \"\$c\"; return 0; }; done; return 1; }\n")
            append("p=\$(pick magisk /debug_ramdisk/magisk /sbin/magisk /system/bin/magisk) && ")
            append("echo \"bin.magisk=\$p\" && echo \"ver.magisk=\$(\"\$p\" -v 2>&1 | head -n 1)\"\n")
            append("p=\$(pick ksud /data/adb/ksud /data/adb/ksu/bin/ksud) && ")
            append("echo \"bin.ksud=\$p\" && echo \"ver.ksud=\$(\"\$p\" -V 2>&1 | head -n 1)\"\n")
            append("p=\$(pick apd /data/adb/apd /data/adb/ap/bin/apd) && ")
            append("echo \"bin.apd=\$p\" && echo \"ver.apd=\$(\"\$p\" -V 2>&1 | head -n 1)\"\n")
            append("if [ -L /data/adb/metamodule ] || [ -d /data/adb/metamodule ]; then ")
            append("t=\$(readlink /data/adb/metamodule 2>/dev/null); [ -n \"\$t\" ] || t=metamodule; ")
            append("echo \"metamodule=\${t##*/}\"; fi\n")
            append("for f in /data/adb/modules/*/module.prop; do [ -f \"\$f\" ] || continue; ")
            append("if grep -qiE '^metamodule=(1|true)[[:space:]]*\$' \"\$f\"; then d=\${f%/module.prop}; ")
            append("[ -e \"\$d/disable\" ] || [ -e \"\$d/remove\" ] || echo \"metamodule=\${d##*/}\"; fi; done\n")
            append("grep -qw overlay /proc/filesystems 2>/dev/null && echo overlay=1\n")
            append("[ -d $update ] && echo module.update=1\n")
            append("[ -d $module ] && echo module.installed=1\n")
            append("[ -e $module/update ] && echo module.pending=1\n")
            append("[ -e $module/disable ] && echo module.disabled=1\n")
            append("[ -e $module/remove ] && echo module.remove=1\n")
            append("exit 0")
        }
    }

    fun parseProbe(output: String): SystemizerProbe {
        val values = mutableMapOf<String, MutableList<String>>()
        output.lineSequence().forEach { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) return@forEach
            val key = line.substring(0, separator).trim()
            val value = line.substring(separator + 1).trim()
            values.getOrPut(key) { mutableListOf() } += value
        }
        val metamodule = values["metamodule"].orEmpty().firstOrNull { it.isNotBlank() }
        val manager = RootManagerKind.entries.firstNotNullOfOrNull { kind ->
            val binary = values["bin.${kind.binaryName}"].orEmpty().firstOrNull { it.startsWith('/') }
                ?: return@firstNotNullOfOrNull null
            RootManagerInfo(
                kind = kind,
                binary = binary,
                version = values["ver.${kind.binaryName}"].orEmpty().firstOrNull().orEmpty(),
                metamodule = if (kind == RootManagerKind.KERNELSU) metamodule else null,
                kernelOverlay = values["overlay"].orEmpty().any { it == "1" },
            )
        }
        val flag = { name: String -> values["module.$name"].orEmpty().any { it == "1" } }
        val state = when {
            flag("remove") -> SystemizerModuleState.PENDING_REMOVAL
            flag("update") || flag("pending") -> SystemizerModuleState.PENDING_INSTALL
            flag("installed") && flag("disabled") -> SystemizerModuleState.DISABLED
            flag("installed") -> SystemizerModuleState.INSTALLED
            else -> SystemizerModuleState.NONE
        }
        return SystemizerProbe(manager, state)
    }

    /**
     * 在后台启动安装：脚本经 stdin 写入 Root 工作目录，脱离当前 su 会话运行，
     * 输出写入日志、结束时写入退出码，由 [pollScript] 轮询读取。
     */
    fun startInstallScript(moduleId: String): String {
        val dir = quote(ROOT_WORK_DIR)
        val script = quote("$ROOT_WORK_DIR/$moduleId.sh")
        val log = quote("$ROOT_WORK_DIR/$moduleId.log")
        val exit = quote("$ROOT_WORK_DIR/$moduleId.exit")
        return "mkdir -p $dir && chmod 700 $dir && rm -f $log $exit && cat > $script && chmod 700 $script && " +
            "if command -v setsid >/dev/null 2>&1; then (setsid sh $script </dev/null >/dev/null 2>&1 &); " +
            "else (nohup sh $script </dev/null >/dev/null 2>&1 &); fi; echo started"
    }

    fun installScriptBody(moduleId: String, command: String): String {
        val log = quote("$ROOT_WORK_DIR/$moduleId.log")
        val exit = quote("$ROOT_WORK_DIR/$moduleId.exit")
        val exitTmp = quote("$ROOT_WORK_DIR/$moduleId.exit.tmp")
        return "#!/system/bin/sh\n" +
            "$command > $log 2>&1\n" +
            "echo \$? > $exitTmp\n" +
            "mv -f $exitTmp $exit\n"
    }

    fun pollScript(moduleId: String): String {
        val log = quote("$ROOT_WORK_DIR/$moduleId.log")
        val exit = quote("$ROOT_WORK_DIR/$moduleId.exit")
        return "if [ -f $exit ]; then printf 'EXIT=%s\\n' \"\$(cat $exit)\"; else echo RUNNING; fi; " +
            "tail -c $LOG_TAIL_BYTES $log 2>/dev/null; exit 0"
    }

    data class PollResult(val finished: Boolean, val exitCode: Int?, val log: String)

    fun parsePoll(output: String): PollResult {
        val firstLine = output.substringBefore('\n')
        val rest = if ('\n' in output) output.substringAfter('\n') else ""
        return when {
            firstLine.startsWith("EXIT=") -> PollResult(
                finished = true,
                exitCode = firstLine.removePrefix("EXIT=").trim().toIntOrNull(),
                log = rest.trimEnd(),
            )
            else -> PollResult(finished = false, exitCode = null, log = rest.trimEnd())
        }
    }

    fun cleanupScript(moduleId: String): String {
        val base = "$ROOT_WORK_DIR/$moduleId"
        return "rm -f ${quote("$base.sh")} ${quote("$base.exit")} ${quote("$base.exit.tmp")} ${quote("$base.log")}; exit 0"
    }

    /** 移除：未生效的更新目录直接删除，已在生效位置的模块打上 remove 标记，重启后由管理器删除。 */
    fun removeScript(moduleId: String): String {
        val module = quote("$MODULES_DIR/$moduleId")
        val update = quote("$MODULES_UPDATE_DIR/$moduleId")
        return "rm -rf $update; if [ -d $module ]; then touch $module/remove || exit 1; fi; echo removed"
    }

    const val REBOOT_COMMAND = "svc power reboot || reboot"

    /** 命令输出最后一条非空行，作为失败原因展示；完整输出另行提供。 */
    fun lastMeaningfulLine(output: String): String? =
        output.lineSequence().map(String::trim).lastOrNull { it.isNotEmpty() }

    private const val LOG_TAIL_BYTES = 16_000

    private fun Char.isAsciiLetterOrDigit(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private fun safeFileName(name: String): String =
        name.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }.joinToString("")
            .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "file"

    private fun singleLine(value: String): String =
        value.map { if (it == '\n' || it == '\r' || it.isISOControl()) ' ' else it }.joinToString("").trim()

    private fun xmlEscape(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when (char) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(char)
            }
        }
    }

    internal fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
