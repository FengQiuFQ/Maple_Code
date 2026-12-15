package io.github.mangi.eta.agent.skill

import android.content.Context
import android.content.res.AssetManager
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.SkillRegistryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

private const val BUILTIN_SKILL_MANIFEST_ASSET = "builtin_skills/manifest.json"
internal const val BUILTIN_SKILL_SOURCE = "builtin"
internal const val USER_SKILL_SOURCE = "user"
private const val BUILTIN_SOURCE = BUILTIN_SKILL_SOURCE
private const val USER_SOURCE = USER_SKILL_SOURCE
private const val INSTALL_STATE_INSTALLED = "installed"
private const val INSTALL_STATE_REMOVED_BUILTIN = "removed_builtin"
private const val BUILTIN_ARCHIVE_MARKER = ".maple-builtin-sha256"

private fun requireSafeBuiltinAssetPath(path: String, prefix: String = "builtin_skills/") {
    require(path.startsWith(prefix) && path.split('/').all {
        it.isNotEmpty() && it != "." && it != ".." && '\\' !in it && ':' !in it && '\u0000' !in it
    }) { "内置 Skill 资源路径无效" }
}

/** 内置归档只在首次读取时展开到私有 staging，限制与用户 Skill 包保持同一量级。 */
internal fun extractBuiltinSkillArchive(input: InputStream, targetRoot: File, expectedSha256: String) {
    require(!Files.isSymbolicLink(targetRoot.toPath())) { "内置 Skill 暂存目录无效" }
    require(targetRoot.isDirectory || targetRoot.mkdirs()) { "内置 Skill 暂存目录创建失败" }
    val digest = MessageDigest.getInstance("SHA-256")
    val digestInput = DigestInputStream(input.buffered(), digest)
    val root = targetRoot.canonicalFile.toPath()
    val paths = mutableSetOf<String>()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var totalBytes = 0L
    var entryCount = 0
    ZipInputStream(digestInput).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            require(++entryCount <= 2_048) { "内置 Skill 归档条目过多" }
            val relativePath = entry.name.removeSuffix("/")
            val segments = relativePath.split('/')
            require(segments.size <= 16 && segments.all {
                it.length in 1..255 && it != "." && it != ".." && '\\' !in it && ':' !in it && '\u0000' !in it
            }) { "内置 Skill 归档路径无效" }
            require(relativePath != BUILTIN_ARCHIVE_MARKER && paths.add(relativePath.lowercase(Locale.ROOT))) {
                "内置 Skill 归档条目重复"
            }
            val target = File(targetRoot, relativePath)
            require(!Files.isSymbolicLink(target.toPath()) && target.canonicalFile.toPath().let { it.startsWith(root) && it != root }) {
                "内置 Skill 归档路径超出暂存目录"
            }
            if (entry.isDirectory) {
                require(target.isDirectory || target.mkdirs()) { "内置 Skill 资源目录创建失败" }
                require(zip.read() == -1) { "内置 Skill 目录条目包含数据" }
            } else {
                require(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true) {
                    "内置 Skill 资源父目录创建失败"
                }
                require(!target.exists() || target.isFile) { "内置 Skill 资源路径冲突" }
                var fileBytes = 0L
                val limit = if (relativePath == "SKILL.md") 512L * 1_024 else 32L * 1_024 * 1_024
                target.outputStream().buffered().use { output ->
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        fileBytes += read
                        totalBytes += read
                        require(fileBytes <= limit && totalBytes <= 128L * 1_024 * 1_024) {
                            "内置 Skill 资源大小超出限制"
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            zip.closeEntry()
        }
        // nextEntry 在中央目录前结束；摘要仍需覆盖归档的剩余字节。
        while (digestInput.read(buffer) >= 0) Unit
    }
    val actualSha256 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    require(actualSha256 == expectedSha256) { "内置 Skill 归档摘要不匹配" }
}

internal fun isSafeBuiltinSkillInstallation(targetDir: File): Boolean {
    val skillFile = File(targetDir, "SKILL.md")
    return !Files.isSymbolicLink(targetDir.toPath()) &&
        !Files.isSymbolicLink(skillFile.toPath()) &&
        skillFile.isFile
}

/** 内置技能 manifest 条目。 */
private data class BuiltinSkillAsset(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val assetPath: String = "",
    val archiveAssetPath: String = "",
    val archiveSha256: String = "",
    val indexFromManifest: Boolean = false,
    val groupId: String = BuiltinSkillGroup.UNGROUPED.id,
    val compatibility: String? = null,
    val metadata: Map<String, String> = emptyMap(),
    val hasScripts: Boolean = false,
    val hasReferences: Boolean = false,
    val hasAssets: Boolean = false,
    val hasEvals: Boolean = false,
)

/** 注册表中的技能状态记录。 */
private data class SkillRegistryEntry(
    val enabled: Boolean = true,
    val source: String = USER_SOURCE,
    val installState: String = INSTALL_STATE_INSTALLED,
)

// =====================================================================================
// SkillRegistryStore — 持久化技能安装元数据；技能正文仍保留在文件树中。
// =====================================================================================

private class SkillRegistryStore(
    context: Context,
) {
    private val appContext = context.applicationContext

    fun readStrict(): LinkedHashMap<String, SkillRegistryEntry> = runBlocking(Dispatchers.IO) {
        EtaDatabase.get(appContext)
            .skillDao()
            .registryEntries()
            .associateTo(linkedMapOf()) { entity ->
                entity.skillId to SkillRegistryEntry(
                    enabled = entity.enabled,
                    source = entity.source.ifBlank { USER_SOURCE },
                    installState = entity.installState.ifBlank { INSTALL_STATE_INSTALLED },
                )
            }
    }

    fun write(entries: Map<String, SkillRegistryEntry>) {
        runBlocking(Dispatchers.IO) {
            EtaDatabase.get(appContext)
                .skillDao()
                .replaceRegistry(
                    entries.toSortedMap().map { (skillId, value) ->
                        SkillRegistryEntity(
                            skillId = skillId,
                            enabled = value.enabled,
                            source = value.source,
                            installState = value.installState,
                        )
                    }
                )
        }
    }

    fun set(skillId: String, entry: SkillRegistryEntry) {
        runBlocking(Dispatchers.IO) {
            EtaDatabase.get(appContext)
                .skillDao()
                .upsertRegistryEntry(
                    SkillRegistryEntity(
                        skillId = skillId,
                        enabled = entry.enabled,
                        source = entry.source,
                        installState = entry.installState,
                    )
                )
        }
    }

    fun setAll(entries: Map<String, SkillRegistryEntry>) {
        runBlocking(Dispatchers.IO) {
            EtaDatabase.get(appContext).skillDao().insertRegistryEntries(
                entries.map { (skillId, entry) ->
                    SkillRegistryEntity(
                        skillId = skillId,
                        enabled = entry.enabled,
                        source = entry.source,
                        installState = entry.installState,
                    )
                },
            )
        }
    }

    fun remove(skillId: String) {
        runBlocking(Dispatchers.IO) {
            EtaDatabase.get(appContext)
                .skillDao()
                .deleteRegistryEntry(skillId)
        }
    }
}

// =====================================================================================
// BuiltinSkillAssetStore — 从 assets 读取并安装内置技能
// =====================================================================================

private class BuiltinSkillAssetStore(
    private val context: Context,
    private val skillsRoot: File,
) {
    private val builtins: List<BuiltinSkillAsset> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        context.assets.open(BUILTIN_SKILL_MANIFEST_ASSET).bufferedReader().use { reader ->
            val json = JSONObject(reader.readText())
            val arr = json.getJSONArray("skills")
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val metadata = obj.optJSONObject("metadata")
                BuiltinSkillAsset(
                    id = obj.optString("id"),
                    name = obj.optString("name"),
                    description = obj.optString("description"),
                    assetPath = obj.optString("assetPath"),
                    archiveAssetPath = obj.optString("archiveAssetPath"),
                    archiveSha256 = obj.optString("archiveSha256").lowercase(Locale.ROOT),
                    indexFromManifest = obj.optBoolean("indexFromManifest") || obj.optString("archiveAssetPath").isNotBlank(),
                    groupId = obj.optString("groupId").takeIf { id -> BuiltinSkillGroup.entries.any { it.id == id } }
                        ?: BuiltinSkillGroup.UNGROUPED.id,
                    compatibility = obj.optString("compatibility").takeIf(String::isNotBlank),
                    metadata = metadata?.let { values ->
                        values.keys().asSequence().associateWith(values::getString)
                    }.orEmpty(),
                    hasScripts = obj.optBoolean("hasScripts"),
                    hasReferences = obj.optBoolean("hasReferences"),
                    hasAssets = obj.optBoolean("hasAssets"),
                    hasEvals = obj.optBoolean("hasEvals"),
                )
            }.also { skills ->
                require(skills.map { it.id }.distinct().size == skills.size) { "内置 Skill 清单名称重复" }
                skills.forEach { skill ->
                    require(Regex("[a-z0-9]+(?:-[a-z0-9]+)*").matches(skill.id)) { "内置 Skill 名称无效" }
                    requireSafeBuiltinAssetPath(skill.assetPath)
                    if (skill.archiveAssetPath.isNotBlank()) {
                        requireSafeBuiltinAssetPath(skill.archiveAssetPath, "builtin_skill_packages/")
                        require(Regex("[0-9a-f]{64}").matches(skill.archiveSha256)) { "内置 Skill 归档摘要无效" }
                    }
                }
            }
        }
    }

    fun listBuiltins(): List<BuiltinSkillAsset> = builtins

    fun findBuiltin(skillId: String): BuiltinSkillAsset? =
        listBuiltins().firstOrNull { it.id == skillId }

    fun seedMissingBuiltins(registryStore: SkillRegistryStore) {
        val registry = registryStore.readStrict()
        val currentBuiltins = listBuiltins()
        val builtinIds = currentBuiltins.mapTo(mutableSetOf()) { it.id }
        var changed = false

        // 清理已从 manifest 下线的旧内置技能，不动用户自行安装的同名技能。
        val retiredIds = registry.entries
            .filter { (id, entry) -> entry.source == BUILTIN_SOURCE && id !in builtinIds }
            .map { it.key }
        retiredIds.forEach { retiredId ->
            val targetDir = File(skillsRoot, retiredId)
            if (Files.exists(targetDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                deleteSkillPathWithoutFollowingLinks(skillsRoot, targetDir)
            }
            registry.remove(retiredId)
            changed = true
        }

        currentBuiltins.forEach { builtin ->
            val entry = registry[builtin.id]
            if (entry?.installState == INSTALL_STATE_REMOVED_BUILTIN) return@forEach
            if (entry?.source == USER_SOURCE) return@forEach
            val targetDir = File(skillsRoot, builtin.id)
            // 新增内置名称与已有用户目录碰撞时，保留目录及其用户归属。
            if (entry == null && Files.exists(targetDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                registry[builtin.id] = SkillRegistryEntry(source = USER_SOURCE)
                changed = true
                return@forEach
            }
            if (!builtin.indexFromManifest) {
                if (!isSafeBuiltinSkillInstallation(targetDir)) {
                    installBuiltinInternal(builtin)
                } else {
                    syncBuiltinSkillFileIfChanged(builtin, targetDir)
                }
            }
            if (entry?.source == BUILTIN_SOURCE && entry.installState == INSTALL_STATE_INSTALLED) {
                return@forEach
            }
            registry[builtin.id] = SkillRegistryEntry(
                enabled = true,
                source = BUILTIN_SOURCE,
                installState = INSTALL_STATE_INSTALLED,
            )
            changed = true
        }
        if (changed) registryStore.write(registry)
    }

    private fun syncBuiltinSkillFileIfChanged(builtin: BuiltinSkillAsset, targetDir: File) {
        val assetBytes = runCatching {
            context.assets.open("${builtin.assetPath}/SKILL.md").use { it.readBytes() }
        }.getOrNull() ?: return
        val localFile = File(targetDir, "SKILL.md")
        val localBytes = runCatching { localFile.readBytes() }.getOrNull()
        if (localBytes == null || !localBytes.contentEquals(assetBytes)) {
            localFile.writeBytes(assetBytes)
        }
    }

    fun copyBuiltin(builtin: BuiltinSkillAsset, targetDir: File) {
        if (builtin.archiveAssetPath.isNotBlank()) {
            context.assets.open(builtin.archiveAssetPath).use { input ->
                extractBuiltinSkillArchive(input, targetDir, builtin.archiveSha256)
            }
        } else {
            copyAssetRecursively(context.assets, builtin.assetPath, targetDir)
        }
    }

    private fun installBuiltinInternal(builtin: BuiltinSkillAsset) {
        val targetDir = File(skillsRoot, builtin.id)
        if (Files.exists(targetDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (!deleteSkillPathWithoutFollowingLinks(skillsRoot, targetDir)) {
                error("无法安全清理内置 Skill 目录：${builtin.id}")
            }
        }
        copyBuiltin(builtin, targetDir)
    }

    private fun copyAssetRecursively(assetManager: AssetManager, assetPath: String, target: File) {
        val children = assetManager.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assetManager.open(assetPath).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            return
        }
        if (!target.exists()) target.mkdirs()
        children.forEach { child ->
            copyAssetRecursively(assetManager, "$assetPath/$child", File(target, child))
        }
    }
}

// =====================================================================================
// SkillIndexService — 扫描、索引、管理技能
// =====================================================================================

class SkillIndexService(
    private val context: Context,
    private val skillsRoot: File,
) {
    private val indexLock = Any()
    private val registryStore = SkillRegistryStore(context.applicationContext)
    private val builtinStore = BuiltinSkillAssetStore(context.applicationContext, skillsRoot)
    private val groupStore = SkillGroupStore(context.applicationContext)
    private val builtinGroups by lazy { builtinStore.listBuiltins().associate { it.id to it.groupId } }

    @Volatile
    private var builtinsSeeded = false

    @Volatile
    private var cachedManagementEntries: List<SkillIndexEntry>? = null

    private var cachedRegistry: Map<String, SkillRegistryEntry>? = null
    private val materializedBuiltins = mutableSetOf<String>()

    /**
     * 所有可读写索引的入口都先在同一把跨进程锁内完成待处理文件事务与 Room 快照恢复。
     * 仅能读取文件、不具备 registry 恢复能力的 Loader 会由锁实现保持 fail-closed。
     */
    internal fun <T> withMutationLock(block: () -> T): T = SkillMutationLock.withLock(
        skillsRoot = skillsRoot,
        recoveryHandler = ::restoreRecoveredRegistry,
        block = block,
    )

    fun seedBuiltinSkillsIfNeeded() {
        withMutationLock {
            if (builtinsSeeded) return@withMutationLock
            synchronized(indexLock) {
                seedBuiltinSkillsLocked()
            }
        }
    }

    fun listSkillsForManagement(forceRefresh: Boolean = false): List<SkillIndexEntry> =
        withMutationLock {
            synchronized(indexLock) {
                if (forceRefresh) builtinsSeeded = false
                seedBuiltinSkillsLocked()
                val registry = registryStore.readStrict()
                if (forceRefresh || registry != cachedRegistry) cachedManagementEntries = null
                cachedManagementEntries ?: buildManagementEntries(registry).also {
                    cachedManagementEntries = it
                    cachedRegistry = registry
                }
            }
        }

    fun listInstalledSkills(): List<SkillIndexEntry> =
        listSkillsForManagement().filter { it.installed && it.enabled }

    internal fun contextForRun(): SkillContext = withMutationLock {
        val available = listInstalledSkills().filter { SkillCompatibilityChecker.evaluate(it).available }
        if (available.isEmpty()) return@withMutationLock SkillContext.EMPTY
        val groups = groupStore.snapshot(available, builtinGroups).groups.map { group ->
            group.copy(name = group.displayName(context))
        }
        SkillContext(available, groups)
    }

    fun listGroupedSkillsForManagement(forceRefresh: Boolean = false): SkillManagementSnapshot =
        withMutationLock {
            synchronized(indexLock) {
                groupStore.snapshot(
                    skills = listSkillsForManagement(forceRefresh),
                    builtinGroups = builtinGroups,
                )
            }
        }

    fun createSkillGroup(name: String): String = withMutationLock {
        synchronized(indexLock) {
            groupStore.create(name)
        }
    }

    fun moveSkillToGroup(skillId: String, groupId: String) {
        withMutationLock {
            synchronized(indexLock) {
                if (listSkillsForManagement().none { it.id == skillId }) {
                    throw SkillGroupException(SkillGroupError.SKILL_NOT_FOUND)
                }
                groupStore.moveSkill(skillId, groupId)
            }
        }
    }

    fun moveSkillGroup(groupId: String, offset: Int) {
        withMutationLock {
            synchronized(indexLock) { groupStore.moveGroup(groupId, offset) }
        }
    }

    fun setSkillGroupEnabled(groupId: String, enabled: Boolean) {
        withMutationLock {
            synchronized(indexLock) {
                val snapshot = listGroupedSkillsForManagement()
                val group = snapshot.groups.firstOrNull { it.id == groupId }
                    ?: throw SkillGroupException(SkillGroupError.GROUP_NOT_FOUND)
                val skillIds = group.skillIds.toSet()
                val entries = snapshot.skills.filter { it.id in skillIds && it.installed }
                if (entries.isNotEmpty()) {
                    registryStore.setAll(entries.associate { entry ->
                        entry.id to SkillRegistryEntry(
                            enabled = enabled,
                            source = entry.source,
                            installState = INSTALL_STATE_INSTALLED,
                        )
                    })
                    invalidateIndexLocked()
                }
            }
        }
    }

    fun findInstalledSkill(identifier: String): SkillIndexEntry? {
        val normalized = SkillParser.normalizeSkillLookup(identifier)
        if (normalized.isBlank()) return null
        return withMutationLock {
            synchronized(indexLock) {
                val entries = listSkillsForManagement().filter { it.installed }
                val entry = entries.firstOrNull { it.id == identifier }
                    ?: entries.firstOrNull { SkillParser.normalizeSkillLookup(it.id) == normalized }
                    ?: entries.firstOrNull { SkillParser.normalizeSkillLookup(it.name) == normalized }
                    ?: entries.firstOrNull { SkillParser.normalizeSkillLookup(it.skillFilePath) == normalized }
                    ?: entries.firstOrNull { SkillParser.normalizeSkillLookup(it.rootPath) == normalized }
                    ?: return@synchronized null
                // 列表已在同一把锁内核对 registry，缓存不会复活另一进程移除的条目。
                val current = cachedRegistry?.get(entry.id)
                if (current?.installState == INSTALL_STATE_REMOVED_BUILTIN || !(current?.enabled ?: entry.enabled)) {
                    return@synchronized null
                }
                val builtin = builtinStore.findBuiltin(entry.id)
                if (builtin?.indexFromManifest == true && current?.source == BUILTIN_SOURCE) {
                    materializeBuiltinLocked(builtin, reinstall = false)
                    buildBuiltinPlaceholder(builtin, current, installed = true)
                } else {
                    entry.copy(enabled = current?.enabled ?: entry.enabled, source = current?.source ?: entry.source)
                }
            }
        }
    }

    fun setSkillEnabled(skillId: String, enabled: Boolean): SkillIndexEntry {
        return withMutationLock {
            synchronized(indexLock) {
                invalidateIndexLocked()
                val entry = listSkillsForManagement().firstOrNull { it.id == skillId && it.installed }
                    ?: throw IllegalArgumentException("未找到已安装 skill：$skillId")
                registryStore.set(
                    entry.id,
                    SkillRegistryEntry(enabled = enabled, source = entry.source, installState = INSTALL_STATE_INSTALLED),
                )
                invalidateIndexLocked()
                entry.copy(enabled = enabled)
            }
        }
    }

    fun deleteSkill(skillId: String): Boolean {
        return withMutationLock {
            synchronized(indexLock) {
                invalidateIndexLocked()
                val entry = listSkillsForManagement().firstOrNull { it.id == skillId && it.installed }
                    ?: return@synchronized false
                val target = File(entry.rootPath)
                if (entry.source == BUILTIN_SOURCE && !Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    registryStore.set(
                        entry.id,
                        SkillRegistryEntry(enabled = false, source = BUILTIN_SOURCE, installState = INSTALL_STATE_REMOVED_BUILTIN),
                    )
                    materializedBuiltins -= entry.id
                    invalidateIndexLocked()
                    return@synchronized true
                }
                val targetDir = managedSkillDirectory(entry) ?: return@synchronized false
                val registrySnapshot = captureRegistryRecoverySnapshots(listOf(entry.id)).single()
                val operation = runCatching {
                    createSkillRecoveryOperationDirectory(skillsRoot)
                }.getOrElse { return@synchronized false }
                val workRoot = skillInstallerWorkRoot(skillsRoot)
                val backupRoot = File(operation, "backup")
                if (!backupRoot.mkdir()) {
                    deleteSkillPathWithoutFollowingLinks(workRoot, operation)
                    return@synchronized false
                }
                val backupDir = File(backupRoot, entry.id)
                var registryMutationStarted = false
                try {
                    val journal = PendingSkillRecoveryJournal.begin(
                        skillsRoot = skillsRoot,
                        operationDirectory = operation,
                        records = listOf(
                            SkillRecoveryRecord(
                                id = entry.id,
                                originalTargetExisted = true,
                                registrySnapshot = registrySnapshot,
                            )
                        ),
                    )
                    moveSkillDirectoryAtomically(targetDir, backupDir)
                    journal.markBackupCompleted(entry.id)
                    registryMutationStarted = true
                    if (entry.source == BUILTIN_SOURCE) {
                        registryStore.set(
                            entry.id,
                            SkillRegistryEntry(
                                enabled = false,
                                source = BUILTIN_SOURCE,
                                installState = INSTALL_STATE_REMOVED_BUILTIN,
                            ),
                        )
                    } else {
                        registryStore.remove(entry.id)
                    }
                    invalidateIndexLocked()
                    materializedBuiltins -= entry.id
                    journal.clear()
                    true
                } catch (error: Exception) {
                    val journalExists = Files.exists(
                        File(operation, JOURNAL_FILE_NAME).toPath(),
                        LinkOption.NOFOLLOW_LINKS,
                    )
                    val rollbackComplete = !journalExists || runCatching {
                        val recovered = recoverPendingSkillOperations(skillsRoot)
                        restoreRecoveredRegistry(recovered)
                        completeRecoveredSkillOperations(skillsRoot, recovered)
                    }.isSuccess
                    if (!rollbackComplete) {
                        throw SkillRecoveryRequiredException(
                            "Skill 删除失败，且文件或 registry 尚未完整恢复",
                            error,
                        )
                    }
                    invalidateIndexLocked()
                    if (registryMutationStarted) throw error
                    false
                } finally {
                    if (!Files.exists(
                            File(operation, JOURNAL_FILE_NAME).toPath(),
                            LinkOption.NOFOLLOW_LINKS,
                        )
                    ) {
                        // 成功删除时备份内可能含历史 symlink，必须只 unlink，不能递归跟随。
                        deleteSkillPathWithoutFollowingLinks(workRoot, operation)
                    }
                }
            }
        }
    }

    fun installBuiltinSkill(skillId: String): SkillIndexEntry {
        return withMutationLock {
            synchronized(indexLock) {
                seedBuiltinSkillsLocked()
                val builtin = builtinStore.findBuiltin(skillId)
                    ?: throw IllegalArgumentException("未找到内置 skill：$skillId")
                materializeBuiltinLocked(builtin, reinstall = true)
                invalidateIndexLocked()
                findInstalledSkill(skillId)
                    ?: throw IllegalStateException("安装内置 skill 后索引失败：$skillId")
            }
        }
    }

    /** 文件提交成功后，以单次 Room 事务登记用户 Skill，并同步清除索引缓存。 */
    internal fun registerInstalledUserSkills(skillIds: List<String>) {
        withMutationLock {
            synchronized(indexLock) {
                require(skillIds.none { builtinStore.findBuiltin(it) != null }) {
                    "不能把内置 Skill 登记为用户 Skill"
                }
                val registry = registryStore.readStrict()
                skillIds.distinct().forEach { skillId ->
                    registry[skillId] = SkillRegistryEntry(
                        enabled = true,
                        source = USER_SOURCE,
                        installState = INSTALL_STATE_INSTALLED,
                    )
                }
                registryStore.write(registry)
                invalidateIndexLocked()
            }
        }
    }

    /** 在正式目录发生任何移动前，持久化事务涉及 id 的完整旧 registry 状态。 */
    internal fun captureRegistryRecoverySnapshots(
        skillIds: List<String>,
    ): List<SkillRegistryRecoverySnapshot> = synchronized(indexLock) {
        val registry = registryStore.readStrict()
        skillIds.distinct().map { skillId ->
            val entry = registry[skillId]
            if (entry == null) {
                SkillRegistryRecoverySnapshot(skillId = skillId, entryExisted = false)
            } else {
                SkillRegistryRecoverySnapshot(
                    skillId = skillId,
                    entryExisted = true,
                    enabled = entry.enabled,
                    source = entry.source,
                    installState = entry.installState,
                )
            }
        }
    }

    /** 文件恢复完成后，以单次 Room 事务还原全部旧快照；失败时调用方保留 journal。 */
    internal fun restoreRecoveredRegistry(recovered: List<RecoveredSkillOperation>) {
        if (recovered.isEmpty()) return
        synchronized(indexLock) {
            val registry = registryStore.readStrict()
            recovered.flatMap { it.records }.forEach { record ->
                materializedBuiltins -= record.id
                val snapshot = record.registrySnapshot
                if (snapshot.entryExisted) {
                    registry[snapshot.skillId] = SkillRegistryEntry(
                        enabled = snapshot.enabled,
                        source = snapshot.source,
                        installState = snapshot.installState,
                    )
                } else {
                    registry.remove(snapshot.skillId)
                }
            }
            registryStore.write(registry)
            invalidateIndexLocked()
        }
    }

    internal fun isBuiltinSkillId(skillId: String): Boolean =
        synchronized(indexLock) { builtinStore.findBuiltin(skillId) != null }

    /** 调用单项 Skill 时才展开；文件树与 registry 复用安装器的跨进程恢复事务。 */
    private fun materializeBuiltinLocked(builtin: BuiltinSkillAsset, reinstall: Boolean) {
        val registry = registryStore.readStrict()[builtin.id]
        require(registry?.source != USER_SOURCE) { "已有同名用户 Skill：${builtin.id}" }
        val target = File(skillsRoot, builtin.id)
        val targetExists = Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)
        require(!targetExists || registry?.source == BUILTIN_SOURCE) { "Skill 目录已有用户内容：${builtin.id}" }
        val safeInstallation = isSafeBuiltinSkillInstallation(target)
        val marker = File(target, BUILTIN_ARCHIVE_MARKER)
        val markerMatches = safeInstallation && builtin.archiveSha256.isNotBlank() &&
            !Files.isSymbolicLink(marker.toPath()) && marker.isFile && marker.length() == 64L &&
            marker.readText() == builtin.archiveSha256
        if (!reinstall && safeInstallation &&
            (builtin.id in materializedBuiltins || markerMatches)
        ) {
            materializedBuiltins += builtin.id
            return
        }
        require(!targetExists || isRecoverableSkillDirectoryTree(skillsRoot, target)) {
            "Skill 目录包含特殊文件：${builtin.id}"
        }

        val operation = createSkillRecoveryOperationDirectory(skillsRoot)
        val workRoot = skillInstallerWorkRoot(skillsRoot)
        try {
            val staging = File(operation, "staging")
            if (targetExists && !reinstall) {
                check(target.copyRecursively(staging)) { "内置 Skill 数据复制失败：${builtin.id}" }
            } else {
                check(staging.mkdir()) { "内置 Skill 暂存目录创建失败" }
            }
            builtinStore.copyBuiltin(builtin, staging)
            val skillFile = File(staging, "SKILL.md")
            require(isSafeBuiltinSkillInstallation(staging) && skillFile.length() <= 512L * 1_024) {
                "内置 Skill 正文无效：${builtin.id}"
            }
            val parsed = requireNotNull(SkillParser.parseSkillFile(skillFile)) { "内置 Skill 正文缺失：${builtin.id}" }
            require(SkillParser.sanitizeSkillId(builtin.id, parsed.frontmatter["name"]) == builtin.id) {
                "内置 Skill 名称与清单不一致：${builtin.id}"
            }
            if (builtin.archiveSha256.isNotBlank()) {
                File(staging, BUILTIN_ARCHIVE_MARKER).writeText(builtin.archiveSha256)
            }
            val backupRoot = File(operation, "backup")
            check(backupRoot.mkdir()) { "内置 Skill 备份目录创建失败" }
            val journal = PendingSkillRecoveryJournal.begin(
                skillsRoot = skillsRoot,
                operationDirectory = operation,
                records = listOf(
                    SkillRecoveryRecord(
                        id = builtin.id,
                        originalTargetExisted = targetExists,
                        registrySnapshot = SkillRegistryRecoverySnapshot(
                            skillId = builtin.id,
                            entryExisted = registry != null,
                            enabled = registry?.enabled ?: false,
                            source = registry?.source.orEmpty(),
                            installState = registry?.installState.orEmpty(),
                        ),
                    )
                ),
            )
            if (targetExists) {
                moveSkillDirectoryAtomically(target, File(backupRoot, builtin.id))
                journal.markBackupCompleted(builtin.id)
            }
            moveSkillDirectoryAtomically(staging, target)
            journal.markNewTargetCommitted(builtin.id)
            registryStore.set(
                builtin.id,
                SkillRegistryEntry(
                    enabled = if (reinstall) true else registry?.enabled ?: true,
                    source = BUILTIN_SOURCE,
                    installState = INSTALL_STATE_INSTALLED,
                ),
            )
            journal.clear()
            materializedBuiltins += builtin.id
            invalidateIndexLocked()
        } catch (error: Exception) {
            if (Files.exists(File(operation, JOURNAL_FILE_NAME).toPath(), LinkOption.NOFOLLOW_LINKS)) {
                val restored = runCatching {
                    val recovered = recoverPendingSkillOperations(skillsRoot)
                    restoreRecoveredRegistry(recovered)
                    completeRecoveredSkillOperations(skillsRoot, recovered)
                }.isSuccess
                if (!restored) throw SkillRecoveryRequiredException("内置 Skill 安装等待恢复：${builtin.id}", error)
            }
            materializedBuiltins -= builtin.id
            invalidateIndexLocked()
            throw error
        } finally {
            if (!Files.exists(File(operation, JOURNAL_FILE_NAME).toPath(), LinkOption.NOFOLLOW_LINKS)) {
                deleteSkillPathWithoutFollowingLinks(workRoot, operation)
            }
        }
    }

    private fun seedBuiltinSkillsLocked() {
        if (builtinsSeeded) return
        if (!skillsRoot.exists() && !skillsRoot.mkdirs()) {
            error("无法创建 Skills 目录：${skillsRoot.absolutePath}")
        }
        builtinStore.seedMissingBuiltins(registryStore)
        builtinsSeeded = true
        invalidateIndexLocked()
    }

    private fun buildManagementEntries(registry: Map<String, SkillRegistryEntry>): List<SkillIndexEntry> {
        val builtinAssets = builtinStore.listBuiltins().associateBy { it.id }
        val indexedBuiltins = builtinAssets.values
            .filter { it.indexFromManifest && registry[it.id]?.source != USER_SOURCE }
        val installed = scanInstalledEntries(registry, builtinAssets) + indexedBuiltins
            .filter { registry[it.id]?.installState != INSTALL_STATE_REMOVED_BUILTIN }
            .map { buildBuiltinPlaceholder(it, registry[it.id], installed = true) }
        val installedIds = installed.mapTo(mutableSetOf()) { it.id }
        val removedBuiltins = builtinAssets.values
            .asSequence()
            .filter { it.id !in installedIds && registry[it.id]?.installState == INSTALL_STATE_REMOVED_BUILTIN }
            .map { buildBuiltinPlaceholder(it, registry[it.id]) }
            .toList()
        return (installed + removedBuiltins).sortedWith(
            compareByDescending<SkillIndexEntry> { it.installed }
                .thenBy { sourceRank(it.source) }
                .thenBy { it.name.lowercase() },
        )
    }

    private fun invalidateIndexLocked() {
        cachedManagementEntries = null
        cachedRegistry = null
    }

    private fun scanInstalledEntries(
        registry: Map<String, SkillRegistryEntry>,
        builtinAssets: Map<String, BuiltinSkillAsset>,
    ): List<SkillIndexEntry> {
        if (!skillsRoot.exists()) return emptyList()
        val canonicalRoot = skillsRoot.canonicalFile.toPath()
        val indexedDirectories = builtinAssets.values
            .filter { it.indexFromManifest && registry[it.id]?.source != USER_SOURCE }
            .mapTo(mutableSetOf()) { File(skillsRoot, it.id).absoluteFile.toPath().normalize() }
        return skillsRoot.walkTopDown()
            .onEnter { dir ->
                dir.name != ".git" &&
                    dir.absoluteFile.toPath().normalize() !in indexedDirectories &&
                    !Files.isSymbolicLink(dir.toPath()) &&
                    runCatching { dir.canonicalFile.toPath().startsWith(canonicalRoot) }.getOrDefault(false)
            }
            .filter {
                it.isFile && it.name == "SKILL.md" && !Files.isSymbolicLink(it.toPath())
            }
            .mapNotNull { skillFile ->
                buildInstalledEntry(skillFile.parentFile ?: return@mapNotNull null, registry, builtinAssets)
            }
            .distinctBy { it.rootPath }
            .toList()
    }

    private fun buildInstalledEntry(
        skillDir: File,
        registry: Map<String, SkillRegistryEntry>,
        builtinAssets: Map<String, BuiltinSkillAsset>,
    ): SkillIndexEntry? {
        val canonicalRoot = skillsRoot.canonicalFile.toPath()
        val canonicalDir = skillDir.canonicalFile
        val canonicalPath = canonicalDir.toPath()
        if (!canonicalPath.startsWith(canonicalRoot) || canonicalPath == canonicalRoot) return null
        val skillFile = File(canonicalDir, "SKILL.md")
        if (Files.isSymbolicLink(skillFile.toPath())) return null
        val parsed = SkillParser.parseSkillFile(skillFile) ?: return null
        val frontmatter = parsed.frontmatter
        val id = SkillParser.sanitizeSkillId(canonicalDir.name, frontmatter["name"])
        val metadata = frontmatter["metadata"]?.let { SkillParser.parseIndentedBlock(it) } ?: emptyMap()
        val registryState = registry[id]
        val builtinAsset = builtinAssets[id]
        return SkillIndexEntry(
            id = id,
            name = frontmatter["name"]?.ifBlank { id } ?: id,
            description = frontmatter["description"]?.trim().orEmpty(),
            compatibility = frontmatter["compatibility"]?.trim(),
            metadata = metadata,
            rootPath = canonicalDir.absolutePath,
            skillFilePath = skillFile.absolutePath,
            hasScripts = File(canonicalDir, "scripts").isDirectory,
            hasReferences = File(canonicalDir, "references").isDirectory,
            hasAssets = File(canonicalDir, "assets").isDirectory,
            hasEvals = File(canonicalDir, "evals").isDirectory,
            enabled = registryState?.enabled ?: true,
            source = registryState?.source?.ifBlank { null }
                ?: if (builtinAsset != null) BUILTIN_SOURCE else USER_SOURCE,
            installed = true,
        )
    }

    private fun buildBuiltinPlaceholder(
        builtin: BuiltinSkillAsset,
        registryState: SkillRegistryEntry?,
        installed: Boolean = false,
    ): SkillIndexEntry {
        val targetDir = File(skillsRoot, builtin.id)
        val skillFile = File(targetDir, "SKILL.md")
        return SkillIndexEntry(
            id = builtin.id,
            name = builtin.name.ifBlank { builtin.id },
            description = builtin.description,
            compatibility = builtin.compatibility,
            metadata = builtin.metadata,
            rootPath = targetDir.absolutePath,
            skillFilePath = skillFile.absolutePath,
            hasScripts = builtin.hasScripts,
            hasReferences = builtin.hasReferences,
            hasAssets = builtin.hasAssets,
            hasEvals = builtin.hasEvals,
            enabled = registryState?.enabled ?: installed,
            source = BUILTIN_SOURCE,
            installed = installed,
        )
    }

    private fun sourceRank(source: String): Int = when (source) {
        BUILTIN_SOURCE -> 0
        else -> 2
    }

    private fun managedSkillDirectory(entry: SkillIndexEntry): File? {
        val canonicalRoot = skillsRoot.canonicalFile.toPath()
        val requested = File(entry.rootPath)
        if (Files.isSymbolicLink(requested.toPath())) return null
        val canonical = runCatching { requested.canonicalFile }.getOrNull() ?: return null
        val candidatePath = canonical.toPath()
        return canonical.takeIf {
            candidatePath.startsWith(canonicalRoot) && candidatePath != canonicalRoot && it.isDirectory
        }
    }
}

// =====================================================================================
// SkillLoader — 加载技能正文和附属资源
// =====================================================================================

class SkillLoader(
    private val skillsRoot: File,
    private val indexService: SkillIndexService? = null,
) {
    private val canonicalSkillsRoot = skillsRoot.canonicalFile
    private val resourceReader = SkillResourceReader(skillsRoot)

    fun load(entry: SkillIndexEntry, triggerReason: String): ResolvedSkillContext? {
        val index = indexService
        return if (index != null) {
            index.withMutationLock {
                val current = index.findInstalledSkill(entry.id) ?: return@withMutationLock null
                loadAfterRecovery(current, triggerReason)
            }
        } else {
            SkillMutationLock.withLock(skillsRoot) {
                loadAfterRecovery(entry, triggerReason)
            }
        }
    }

    private fun loadAfterRecovery(
        entry: SkillIndexEntry,
        triggerReason: String,
    ): ResolvedSkillContext? {
        if (!entry.installed) return null
        val requestedRoot = File(entry.rootPath)
        if (Files.isSymbolicLink(requestedRoot.toPath())) return null
        val skillDir = runCatching { requestedRoot.canonicalFile }.getOrNull() ?: return null
        val rootPath = canonicalSkillsRoot.toPath()
        val skillPath = skillDir.toPath()
        if (!skillPath.startsWith(rootPath) || skillPath == rootPath) return null
        val skillFile = File(skillDir, "SKILL.md")
        if (Files.isSymbolicLink(skillFile.toPath())) return null
        val parsed = SkillParser.parseSkillFile(skillFile) ?: return null
        val loadedReferences = when (val resources = resourceReader.listResources(entry, "references")) {
            is SkillResourceListResult.Success -> resources.resources.map { it.relativePath }
            is SkillResourceListResult.Failure -> emptyList()
        }
        return ResolvedSkillContext(
            skillId = entry.id,
            frontmatter = parsed.frontmatter,
            metadata = entry.metadata,
            bodyMarkdown = parsed.body,
            loadedReferences = loadedReferences,
            scriptsDir = File(skillDir, "scripts").takeIf { it.isDirectory }?.absolutePath,
            assetsDir = File(skillDir, "assets").takeIf { it.isDirectory }?.absolutePath,
            triggerReason = triggerReason,
        )
    }
}

// =====================================================================================
// SkillCompatibilityChecker — 兼容性检查
// =====================================================================================

object SkillCompatibilityChecker {
    fun evaluate(entry: SkillIndexEntry): SkillCompatibilityResult {
        val raw = buildString {
            append(entry.compatibility.orEmpty())
            if (entry.metadata.isNotEmpty()) {
                append(' ')
                append(entry.metadata.values.joinToString(" "))
            }
            append(' ')
            append(entry.description)
        }.lowercase()
        return when {
            raw.contains("apple-") || raw.contains("homekit") || raw.contains("healthkit") ->
                SkillCompatibilityResult(available = false, reason = "不支持 Apple 专属运行时")
            raw.contains("ios") && !raw.contains("android") ->
                SkillCompatibilityResult(available = false, reason = "该 Skill 标注为 iOS 专属")
            else -> SkillCompatibilityResult(available = true)
        }
    }
}

// =====================================================================================
// SkillRuntime — 工厂入口
// =====================================================================================

object SkillRuntime {
    @Volatile
    private var sharedIndexService: SkillIndexService? = null

    fun skillsRoot(context: Context): File = File(context.filesDir, "skills")

    fun createIndexService(context: Context): SkillIndexService {
        sharedIndexService?.let { return it }
        return synchronized(this) {
            sharedIndexService ?: SkillIndexService(
                context = context.applicationContext,
                skillsRoot = skillsRoot(context),
            ).also { sharedIndexService = it }
        }
    }

    fun createLoader(context: Context): SkillLoader =
        SkillLoader(skillsRoot(context), createIndexService(context))

    fun createPackageInstaller(context: Context): SkillPackageInstaller =
        SkillPackageInstaller(
            skillsRoot = skillsRoot(context),
            indexService = createIndexService(context),
        )

    fun createResourceReader(context: Context): SkillResourceReader =
        SkillResourceReader(skillsRoot(context))
}
