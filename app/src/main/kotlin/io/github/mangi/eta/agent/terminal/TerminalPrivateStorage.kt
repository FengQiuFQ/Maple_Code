package io.github.mangi.eta.agent.terminal

import io.github.mangi.eta.agent.device.BoundedFileCopy
import java.io.File

/** 普通模式独立于旧版由 Root 创建的 terminal 父目录，不修改 chroot 的路径和属主。 */
internal object TerminalPrivateStorage {
    fun workspace(filesDir: File): File = directory(filesDir, "workspace")

    fun prootEnvironment(filesDir: File, distribution: LinuxDistribution): File =
        directory(filesDir, "proot/${distribution.wireName}")

    private fun directory(filesDir: File, relative: String): File {
        val independent = File(filesDir, "terminal-user/$relative")
        val legacy = File(filesDir, "terminal/$relative")
        // 已有普通环境继续使用原位置；路径选择不读取 Root 授权，也不搬动已有数据。
        return if (!independent.exists() && legacy.exists()) legacy else independent
    }

    fun isProotPath(path: String?): Boolean =
        path?.let { "/terminal-user/proot/" in it || "/terminal/proot/" in it } == true

    /**
     * 私有工作区的真实状态：所在路径、目录能否建立，以及扣除系统安全余量后还能写入多少字节。
     * 阻塞执行（会创建目录并查询分区空间），调用方放在 IO 线程。
     */
    fun workspaceStatus(filesDir: File): WorkspaceStorageStatus {
        val directory = workspace(filesDir)
        val available = directory.isDirectory || directory.mkdirs()
        val writableBytes = if (available) BoundedFileCopy.availableWriteAllowance(directory) else null
        return WorkspaceStorageStatus(directory.absolutePath, available, writableBytes)
    }
}

internal data class WorkspaceStorageStatus(
    val path: String,
    val available: Boolean,
    /** 可写入的字节数（已扣除系统安全余量）；分区无法测量时为 null。 */
    val writableBytes: Long?,
)
