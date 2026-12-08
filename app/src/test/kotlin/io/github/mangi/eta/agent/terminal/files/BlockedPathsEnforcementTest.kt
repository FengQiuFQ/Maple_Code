package io.github.mangi.eta.agent.terminal.files

import io.github.mangi.eta.agent.terminal.linux.SharedFolderMount
import java.nio.file.NoSuchFileException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedPathsEnforcementTest {
    private val rule = "/home/secret"
    private val policy = BlockedPathPolicy(listOf(rule))

    private fun backend(environment: String = "android") = MemoryBackend(
        environment = environment,
        files = mutableMapOf(
            "/home/secret/key.txt" to "token=abc",
            "/home/public/a.txt" to "hello token",
            "/workspace/mounts/docs/private/plan.txt" to "token plan",
            "/workspace/mounts/docs/open/readme.txt" to "token readme",
        ),
        links = mapOf("/home/public/link.txt" to "/home/secret/key.txt"),
    )

    private fun run(backend: FileToolBackend, tool: String, args: JSONObject, rules: BlockedPathPolicy = policy): JSONObject =
        JSONObject(FileToolDispatcher.execute(backend, tool, args, rules))

    private fun assertBlocked(result: JSONObject) {
        assertFalse(result.toString(), result.getBoolean("ok"))
        assertEquals(result.toString(), "PATH_BLOCKED", result.getString("code"))
        assertTrue("错误信息应点名规则", result.getString("message").contains(rule))
    }

    @Test
    fun readsStatsAndEditsInsideABlockedPathAreRejected() {
        val backend = backend()
        assertBlocked(run(backend, "read_file", JSONObject().put("path", "/home/secret/key.txt")))
        assertBlocked(run(backend, "stat_file", JSONObject().put("path", "/home/secret")))
        assertBlocked(run(backend, "read_file", JSONObject().put("path", "secret/key.txt")))
        assertBlocked(run(backend, "read_file", JSONObject().put("path", "/home/public/../secret/key.txt")))
        assertBlocked(
            run(
                backend,
                "edit_file",
                JSONObject().put("path", "/home/secret/key.txt").put("old_text", "abc").put("new_text", "xyz"),
            ),
        )
        assertEquals("token=abc", backend.files.getValue("/home/secret/key.txt"))
    }

    @Test
    fun symlinkResolvedIntoABlockedPathIsRejected() {
        assertBlocked(run(backend(), "read_file", JSONObject().put("path", "/home/public/link.txt")))
    }

    @Test
    fun writesIntoABlockedPathNeverReachTheBackend() {
        val backend = backend()
        assertBlocked(run(backend, "write_file", JSONObject().put("path", "/home/secret/new.txt").put("content", "x")))
        assertFalse("/home/secret/new.txt" in backend.files)
        assertEquals(0, backend.writes)
    }

    @Test
    fun listingOmitsBlockedEntriesAndReportsTheCount() {
        val result = run(backend(), "list_directory", JSONObject().put("path", "/home"))
        assertTrue(result.toString(), result.getBoolean("ok"))
        val names = (0 until result.getJSONArray("entries").length()).map {
            result.getJSONArray("entries").getJSONObject(it).getString("name")
        }
        assertEquals(listOf("public"), names)
        assertEquals(1, result.getInt("blocked_omitted"))
        assertBlocked(run(backend(), "list_directory", JSONObject().put("path", "/home/secret")))
    }

    @Test
    fun globAndGrepSkipBlockedSubtreesWithoutReadingThem() {
        val backend = backend()
        val glob = run(backend, "glob_files", JSONObject().put("path", "/home").put("pattern", "**/*.txt"))
        assertTrue(glob.toString(), glob.getBoolean("ok"))
        val globPaths = (0 until glob.getJSONArray("matches").length()).map {
            glob.getJSONArray("matches").getJSONObject(it).getString("path")
        }
        assertFalse(globPaths.any { it.startsWith(rule) })
        assertTrue(glob.getJSONArray("skipped").toString().contains("PATH_BLOCKED"))

        val grep = run(backend, "grep_files", JSONObject().put("path", "/home").put("query", "token"))
        assertTrue(grep.toString(), grep.getBoolean("ok"))
        assertFalse(grep.toString().contains("token=abc"))
        assertFalse(backend.reads.any { it.startsWith(rule) })
        assertBlocked(run(backend, "grep_files", JSONObject().put("path", "/home/secret").put("query", "token")))
    }

    @Test
    fun emptyPolicyLeavesTheBackendUntouched() {
        val backend = backend()
        val result = JSONObject(
            FileToolDispatcher.execute(backend, "read_file", JSONObject().put("path", "/home/secret/key.txt"), BlockedPathPolicy.EMPTY),
        )
        assertTrue(result.toString(), result.getBoolean("ok"))
        assertTrue(BlockedPathsFileToolBackend.wrap(backend, BlockedPathPolicy.EMPTY) === backend)
    }

    @Test
    fun linuxSharedFolderPathsAreCheckedAgainstTheirAndroidSource() {
        val linux = BlockedPathsFileToolBackend(
            delegate = backend("linux"),
            policy = BlockedPathPolicy(listOf("/sdcard/Documents/private")),
            linuxMounts = listOf(SharedFolderMount(name = "docs", sourcePath = "/storage/emulated/0/Documents")),
        )
        val blocked = JSONObject(FileToolDispatcher.execute(linux, "read_file", JSONObject().put("path", "/workspace/mounts/docs/private/plan.txt"), BlockedPathPolicy.EMPTY))
        assertEquals(blocked.toString(), "PATH_BLOCKED", blocked.getString("code"))
        val open = JSONObject(FileToolDispatcher.execute(linux, "read_file", JSONObject().put("path", "/workspace/mounts/docs/open/readme.txt"), BlockedPathPolicy.EMPTY))
        assertTrue(open.toString(), open.getBoolean("ok"))
    }

    /** 以 POSIX 路径工作的内存后端：目录由文件路径隐含，[links] 模拟符号链接解析。 */
    private class MemoryBackend(
        override val environment: String,
        val files: MutableMap<String, String>,
        private val links: Map<String, String> = emptyMap(),
    ) : FileToolBackend {
        override val identity: String = "user"
        val reads = mutableListOf<String>()
        var writes = 0

        override fun resolve(path: String): String {
            val absolute = BlockedPaths.normalize(if (path.startsWith("/")) path else "/home/$path")
                ?: throw FileToolException("INVALID_PATH", "invalid")
            return links[absolute] ?: absolute
        }

        override fun stat(path: String): FileToolStat {
            files[path]?.let { content ->
                return FileToolStat(path, path.substringAfterLast('/'), FileToolKind.FILE, content.length.toLong(), "f${content.hashCode()}")
            }
            if (files.keys.any { it.startsWith("$path/") }) {
                return FileToolStat(path, path.substringAfterLast('/'), FileToolKind.DIRECTORY, 0L, "d")
            }
            throw NoSuchFileException(path)
        }

        override fun readBytes(path: String, offset: Long, limit: Int): ByteArray {
            reads += path
            val bytes = files.getValue(path).toByteArray()
            return bytes.copyOfRange(offset.toInt().coerceAtMost(bytes.size), (offset + limit).toInt().coerceAtMost(bytes.size))
        }

        override fun list(path: String, offset: Int, limit: Int, expectedRevision: String?): FileToolDirectoryPage {
            val children = files.keys.filter { it.startsWith("$path/") }
                .map { path + "/" + it.removePrefix("$path/").substringBefore('/') }
                .distinct()
                .sorted()
            val page = children.drop(offset).take(limit).map(::stat)
            return FileToolDirectoryPage(page, offset + page.size, offset + page.size < children.size, "d")
        }

        override fun write(
            path: String,
            bytes: ByteArray,
            append: Boolean,
            expectedRevision: String?,
            expectedSha256: String?,
        ): FileToolWriteResult {
            writes++
            files[path] = (if (append) files[path].orEmpty() else "") + bytes.toString(Charsets.UTF_8)
            return FileToolWriteResult(stat(path), atomic = true)
        }
    }
}
