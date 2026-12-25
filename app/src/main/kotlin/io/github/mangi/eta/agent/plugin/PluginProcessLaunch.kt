package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.terminal.shellQuote
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/** 插件的私有工作目录与安装包、宿主分开，不挂载应用的真实工作区。 */
internal object PluginProcessLaunch {
    fun workspaces(dir: File) = File(dir.parentFile, "workspaces-${dir.name}")

    fun prepareWorkspaces(dir: File): File {
        val destination = workspaces(dir)
        val legacy = File(dir, ".maple-data/host-workspaces")
        if (!Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isDirectory(legacy.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                check(legacy.canonicalFile == File(dir.canonicalFile, ".maple-data/host-workspaces"))
                Files.move(legacy.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } else Files.createDirectory(destination.toPath())
        }
        check(Files.isDirectory(destination.toPath(), LinkOption.NOFOLLOW_LINKS))
        return destination
    }

    fun guestPath(rootfs: File, file: File): String {
        val root = rootfs.canonicalFile.toPath()
        val path = file.canonicalFile.toPath()
        require(path.startsWith(root) && path != root)
        return "/" + root.relativize(path).toString().replace(File.separatorChar, '/')
    }

    fun hostCommand(host: String, directory: String, temporary: String, workspaces: String): String =
        // Network is separately gated from Node 25 onwards. Older installations
        // already permit connections and reject the newer option at startup.
        "cd ${shellQuote(directory)} && " +
            "if node --allow-net --version >/dev/null 2>&1; then set -- --allow-net; else set --; fi && " +
            "exec node --permission \"$@\" " +
            "--allow-fs-read=${shellQuote(host)} --allow-fs-read=${shellQuote(directory)} " +
            "--allow-fs-read=${shellQuote(temporary)} --allow-fs-write=${shellQuote(directory)} " +
            "--allow-fs-write=${shellQuote(temporary)} " +
            "--allow-fs-read=${shellQuote(workspaces)} --allow-fs-write=${shellQuote(workspaces)} " +
            "${shellQuote("$host/host.mjs")} ${shellQuote(directory)} ${shellQuote(workspaces)}"

    fun payload(rootfs: File, native: File, temporary: File, guestTemporary: String, home: String, command: String): String {
        val args = mutableListOf(
            File(native, "libproot_exec.so").absolutePath,
            "-i", "1000:1000", "--link2symlink", "--kill-on-exit", "--sysvipc",
            "-r", rootfs.absolutePath, "-w", home,
        )
        listOf("/dev", "/proc").filter { File(it).isDirectory }.forEach { args += listOf("-b", "$it:$it") }
        args += listOf("-b", "${temporary.absolutePath}:$guestTemporary")
        args += listOf(
            "/usr/bin/env", "-i", "HOME=$home", "USER=maple", "LOGNAME=maple", "SHELL=/bin/sh",
            "LANG=C.UTF-8", "LC_ALL=C.UTF-8", "TMPDIR=$guestTemporary", "NO_COLOR=1",
            "PATH=/usr/local/bin:/usr/bin:/bin", "/bin/sh", "-c", command,
        )
        return "export PROOT_LOADER=${shellQuote(File(native, "libproot_loader.so").absolutePath)} " +
            "PROOT_TMP_DIR=${shellQuote(temporary.absolutePath)}; unset LD_PRELOAD; exec " +
            args.joinToString(" ", transform = ::shellQuote)
    }
}
