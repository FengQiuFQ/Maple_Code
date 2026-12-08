package io.github.mangi.eta.agent.terminal.files

import io.github.mangi.eta.agent.terminal.linux.SharedFolderMount
import io.github.mangi.eta.agent.terminal.linux.SharedFolderMounts

/**
 * 在文件工具后端外层执行“AI 禁止访问的路径”。读、写、编辑、列目录、搜索都经过这里：
 * 请求的绝对路径先按词法检查一次（不触碰文件系统），后端解析出的规范路径再检查一次（跟随符号链接）；
 * 之后每个落到后端的具体路径也都检查。Linux 环境中的共享文件夹路径会换算回 Android 侧来源路径。
 */
internal class BlockedPathsFileToolBackend(
    private val delegate: FileToolBackend,
    private val policy: BlockedPathPolicy,
    private val linuxMounts: List<SharedFolderMount> = emptyList(),
) : FileToolBackend {
    override val environment: String get() = delegate.environment
    override val identity: String get() = delegate.identity

    override fun checkActive() = delegate.checkActive()

    override fun resolve(path: String): String {
        if (path.startsWith('/')) enforce(path)
        return delegate.resolve(path).also(::enforce)
    }

    override fun stat(path: String): FileToolStat {
        enforce(path)
        return delegate.stat(path)
    }

    override fun readBytes(path: String, offset: Long, limit: Int): ByteArray {
        enforce(path)
        return delegate.readBytes(path, offset, limit)
    }

    override fun list(path: String, offset: Int, limit: Int, expectedRevision: String?): FileToolDirectoryPage {
        enforce(path)
        return delegate.list(path, offset, limit, expectedRevision)
    }

    override fun write(
        path: String,
        bytes: ByteArray,
        append: Boolean,
        expectedRevision: String?,
        expectedSha256: String?,
    ): FileToolWriteResult {
        enforce(path)
        return delegate.write(path, bytes, append, expectedRevision, expectedSha256)
    }

    override fun blockedRule(path: String): String? =
        hostCandidates(path).firstNotNullOfOrNull(policy::match)

    private fun enforce(path: String) {
        val rule = blockedRule(path) ?: return
        throw FileToolException("PATH_BLOCKED", BlockedPaths.blockedMessage(path, rule))
    }

    /** 后端路径本身，以及 Linux 共享文件夹在 Android 侧对应的来源路径。 */
    private fun hostCandidates(path: String): List<String> {
        if (environment != "linux" || linuxMounts.isEmpty()) return listOf(path)
        val normalized = BlockedPaths.normalize(path) ?: return listOf(path)
        val root = SharedFolderMounts.LINUX_MOUNTS_ROOT
        if (!normalized.startsWith("$root/")) return listOf(path)
        val rest = normalized.removePrefix("$root/")
        val name = rest.substringBefore('/')
        val tail = rest.substring(name.length)
        val mount = linuxMounts.firstOrNull { it.name == name } ?: return listOf(path)
        return listOf(path, mount.sourcePath + tail)
    }

    companion object {
        /** 没有规则时原样返回，避免无谓的包装。 */
        fun wrap(
            backend: FileToolBackend,
            policy: BlockedPathPolicy = BlockedPaths.policy(),
            linuxMounts: () -> List<SharedFolderMount> = { SharedFolderMounts.current() },
        ): FileToolBackend =
            if (policy.isEmpty || backend is BlockedPathsFileToolBackend) {
                backend
            } else {
                BlockedPathsFileToolBackend(
                    delegate = backend,
                    policy = policy,
                    linuxMounts = if (backend.environment == "linux") linuxMounts() else emptyList(),
                )
            }
    }
}
