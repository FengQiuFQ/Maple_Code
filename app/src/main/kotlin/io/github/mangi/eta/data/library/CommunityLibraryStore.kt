package io.github.mangi.eta.data.library

import android.content.Context
import androidx.annotation.StringRes
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/** 需要等待或会失败的读取：首次加载、已有数据时的后台刷新（失败原因附在数据上）、加载失败。 */
internal sealed interface LibraryLoad<out T> {
    data object Idle : LibraryLoad<Nothing>

    data object Loading : LibraryLoad<Nothing>

    data class Ready<T>(val value: T, val refreshing: Boolean = false, val error: String? = null) : LibraryLoad<T>

    data class Failed(val reason: String) : LibraryLoad<Nothing>
}

internal val <T> LibraryLoad<T>.valueOrNull: T?
    get() = (this as? LibraryLoad.Ready<T>)?.value

/** 正在首次加载或后台刷新。 */
internal fun LibraryLoad<*>.isBusy(): Boolean =
    this is LibraryLoad.Loading || (this as? LibraryLoad.Ready<*>)?.refreshing == true

internal sealed interface GitHubAccountState {
    /** 构建时没有注入 GitHub Client ID。 */
    data object NotConfigured : GitHubAccountState

    data class SignedOut(val error: String? = null) : GitHubAccountState

    data object Starting : GitHubAccountState

    data class AwaitingUser(val code: GitHubDeviceCode) : GitHubAccountState

    data class SignedIn(val login: String) : GitHubAccountState
}

/** 一次写操作；同一个库同时只进行一项。 */
internal enum class LibraryAction { Submit, Delete, Withdraw, Install, Approve, SendBack, Close }

internal sealed interface LibraryTask {
    val action: LibraryAction

    data class Running(
        override val action: LibraryAction,
        val stage: SubmitStage? = null,
        val done: Int = 0,
        val total: Int = 0,
    ) : LibraryTask

    data class Succeeded(override val action: LibraryAction, val url: String? = null) : LibraryTask

    data class Failed(override val action: LibraryAction, val reason: String) : LibraryTask
}

internal data class LibraryKindState(
    val index: LibraryLoad<LibraryIndex> = LibraryLoad.Idle,
    val submissions: LibraryLoad<List<LibrarySubmission>> = LibraryLoad.Idle,
    val canReview: Boolean = false,
    val reviewQueue: LibraryLoad<List<LibraryReviewItem>> = LibraryLoad.Idle,
    val task: LibraryTask? = null,
)

internal data class CommunityLibraryState(
    val account: GitHubAccountState,
    val prompts: LibraryKindState = LibraryKindState(),
    val skills: LibraryKindState = LibraryKindState(),
    val savedPrompts: LibraryLoad<List<SavedPrompt>> = LibraryLoad.Idle,
) {
    fun of(kind: LibraryKind): LibraryKindState = when (kind) {
        LibraryKind.Prompts -> prompts
        LibraryKind.Skills -> skills
    }

    val login: String? get() = (account as? GitHubAccountState.SignedIn)?.login
}

/**
 * 社区库的 App 级状态所有者：GitHub 账号、两个库的索引、我的投稿、待审核队列与本地保存的提示词。
 * 写操作在自己的作用域里运行，离开页面不中断；所有页面看到同一份状态。
 */
internal class CommunityLibraryStore internal constructor(
    context: Context,
    private val http: GitHubHttp = GitHubHttp(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val appContext = context.applicationContext
    private val remote = LibraryRemote(http)
    private val deviceAuth = GitHubDeviceAuth(http)
    private val credentials = GitHubCredentialStore(appContext)
    private val directory = File(appContext.filesDir, "library")
    private val savedFile = File(directory, "saved_prompts.json")
    private val savedWrites = Mutex()
    private val bodyCache = LinkedHashMap<String, String>()
    private var signInJob: Job? = null

    private val _state = MutableStateFlow(CommunityLibraryState(account = initialAccount()))
    val state: StateFlow<CommunityLibraryState> = _state.asStateFlow()

    init {
        scope.launch { loadSavedPrompts() }
        if (_state.value.account is GitHubAccountState.SignedIn) {
            LibraryKind.entries.forEach { refreshReviewPermission(it) }
        }
    }

    private fun initialAccount(): GitHubAccountState {
        if (!deviceAuth.configured) return GitHubAccountState.NotConfigured
        val login = credentials.login()
        return if (login != null && credentials.token() != null) GitHubAccountState.SignedIn(login) else GitHubAccountState.SignedOut()
    }

    private fun token(): String? = if (_state.value.account is GitHubAccountState.SignedIn) credentials.token() else null

    private fun updateKind(kind: LibraryKind, transform: (LibraryKindState) -> LibraryKindState) {
        _state.update { current ->
            when (kind) {
                LibraryKind.Prompts -> current.copy(prompts = transform(current.prompts))
                LibraryKind.Skills -> current.copy(skills = transform(current.skills))
            }
        }
    }

    // ------------------------------------------------------------------ 账号

    fun signIn() {
        if (!deviceAuth.configured) return
        val account = _state.value.account
        if (account is GitHubAccountState.Starting || account is GitHubAccountState.AwaitingUser) return
        signInJob?.cancel()
        _state.update { it.copy(account = GitHubAccountState.Starting) }
        signInJob = scope.launch {
            try {
                val code = deviceAuth.start()
                _state.update { it.copy(account = GitHubAccountState.AwaitingUser(code)) }
                val token = deviceAuth.awaitToken(code)
                val login = http.currentLogin(token)
                val saved = withContext(Dispatchers.IO) { credentials.save(token, login) }
                if (!saved) throw GitHubException(0, text(R.string.maple_library_err_credentials_save, "GitHub 凭据保存失败"))
                _state.update { it.copy(account = GitHubAccountState.SignedIn(login)) }
                LibraryKind.entries.forEach { kind ->
                    refreshReviewPermission(kind)
                    refreshSubmissions(kind)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(account = GitHubAccountState.SignedOut(error.userMessage())) }
            }
        }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        signInJob = null
        if (_state.value.account !is GitHubAccountState.SignedIn) {
            _state.update { it.copy(account = GitHubAccountState.SignedOut()) }
        }
    }

    fun signOut() {
        signInJob?.cancel()
        scope.launch {
            withContext(Dispatchers.IO) { credentials.clear() }
            _state.update { current ->
                current.copy(
                    account = GitHubAccountState.SignedOut(),
                    prompts = current.prompts.copy(submissions = LibraryLoad.Idle, canReview = false, reviewQueue = LibraryLoad.Idle),
                    skills = current.skills.copy(submissions = LibraryLoad.Idle, canReview = false, reviewQueue = LibraryLoad.Idle),
                )
            }
        }
    }

    // ------------------------------------------------------------------ 浏览

    /** 先显示本地缓存的索引，再从 GitHub 刷新；[force] 为 false 时已有数据不重复刷新。 */
    fun refreshIndex(kind: LibraryKind, force: Boolean = true) {
        val current = _state.value.of(kind).index
        if (current.isBusy()) return
        if (!force && current is LibraryLoad.Ready<*>) return
        val existing = current.valueOrNull
        updateKind(kind) {
            it.copy(index = if (existing != null) LibraryLoad.Ready(existing, refreshing = true) else LibraryLoad.Loading)
        }
        scope.launch {
            val cached = existing ?: withContext(Dispatchers.IO) { readCachedIndex(kind) }
            updateKind(kind) {
                it.copy(index = if (cached != null) LibraryLoad.Ready(cached, refreshing = true) else LibraryLoad.Loading)
            }
            try {
                val index = remote.fetchIndex(kind, token())
                withContext(Dispatchers.IO) { writeCachedIndex(kind, index) }
                updateKind(kind) { it.copy(index = LibraryLoad.Ready(index)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val reason = error.userMessage()
                updateKind(kind) {
                    it.copy(index = if (cached != null) LibraryLoad.Ready(cached, error = reason) else LibraryLoad.Failed(reason))
                }
            }
        }
    }

    suspend fun loadPromptBody(item: LibraryItem): Result<String> = runLoad {
        item.sha256?.let { sha -> synchronized(bodyCache) { bodyCache[sha] } }?.let { return@runLoad it }
        val index = _state.value.prompts.index.valueOrNull ?: throw notLoaded()
        val body = remote.fetchPromptBody(index, item, token())
        item.sha256?.let { sha ->
            synchronized(bodyCache) {
                bodyCache[sha] = body
                if (bodyCache.size > BODY_CACHE_MAX) bodyCache.remove(bodyCache.keys.first())
            }
        }
        body
    }

    suspend fun loadSkillMarkdown(item: LibraryItem): Result<String> = runLoad {
        val index = _state.value.skills.index.valueOrNull ?: throw notLoaded()
        remote.fetchSkillMarkdown(index, item, token())
    }

    /**
     * 下载 Skill 并打成 ZIP，交给 [install]（Skills 页的安装流程，含同名替换确认）。
     * ZIP 留在缓存里，替换确认时会重新读取。
     */
    fun installSkill(item: LibraryItem, install: (File) -> Unit) {
        if (!beginTask(LibraryKind.Skills, LibraryAction.Install)) return
        scope.launch {
            try {
                val index = _state.value.skills.index.valueOrNull ?: throw notLoaded()
                val files = remote.downloadSkill(index, item, token()) { done, total ->
                    updateKind(LibraryKind.Skills) { it.copy(task = LibraryTask.Running(LibraryAction.Install, null, done, total)) }
                }
                val archive = withContext(Dispatchers.IO) { writeSkillArchive(item.slug, files) }
                updateKind(LibraryKind.Skills) { it.copy(task = null) }
                install(archive)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failTask(LibraryKind.Skills, LibraryAction.Install, error)
            }
        }
    }

    // ------------------------------------------------------------------ 本地保存的提示词

    fun savePrompt(prompt: SavedPrompt) {
        scope.launch {
            val stamped = prompt.copy(updatedAt = System.currentTimeMillis())
            mutateSaved { list -> listOf(stamped) + list.filterNot { it.id == stamped.id } }
        }
    }

    fun deleteSavedPrompt(id: String) {
        scope.launch { mutateSaved { list -> list.filterNot { it.id == id } } }
    }

    fun newSavedPromptId(): String = UUID.randomUUID().toString()

    /** 写入全局系统提示词，并把运行时配置重新下发一次；返回是否写入成功。 */
    suspend fun applySystemPrompt(body: String): Boolean = withContext(Dispatchers.IO) {
        val committed = Prefs.setGlobalSystemPrompt(body)
        if (committed) runCatching { RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance) }
        committed
    }

    suspend fun currentSystemPrompt(): String = withContext(Dispatchers.IO) { Prefs.globalSystemPrompt() }

    private suspend fun loadSavedPrompts() {
        _state.update { it.copy(savedPrompts = LibraryLoad.Loading) }
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                if (!savedFile.isFile) emptyList()
                else LibraryJson.decodeFromString(ListSerializer(SavedPrompt.serializer()), savedFile.readText())
            }
        }
        _state.update { current ->
            current.copy(
                savedPrompts = loaded.fold(
                    onSuccess = { LibraryLoad.Ready(it) },
                    onFailure = {
                        LibraryLoad.Failed(text(R.string.maple_library_err_saved_read, "读取本地保存的提示词失败：%1\$s", it.message.orEmpty()))
                    },
                ),
            )
        }
    }

    fun reloadSavedPrompts() {
        scope.launch { loadSavedPrompts() }
    }

    private suspend fun mutateSaved(transform: (List<SavedPrompt>) -> List<SavedPrompt>) {
        savedWrites.withLock {
            val current = _state.value.savedPrompts.valueOrNull ?: return
            val next = transform(current)
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    directory.mkdirs()
                    val temp = File(directory, "saved_prompts.json.tmp")
                    temp.writeText(LibraryJson.encodeToString(ListSerializer(SavedPrompt.serializer()), next))
                    check(temp.renameTo(savedFile) || (savedFile.delete() && temp.renameTo(savedFile)))
                }
            }
            _state.update { state ->
                state.copy(
                    savedPrompts = if (written.isSuccess) {
                        LibraryLoad.Ready(next)
                    } else {
                        LibraryLoad.Ready(current, error = text(R.string.maple_library_err_saved_write, "保存失败，本地内容没有改变"))
                    },
                )
            }
        }
    }

    // ------------------------------------------------------------------ 投稿

    fun refreshSubmissions(kind: LibraryKind) {
        val token = token() ?: return
        val login = _state.value.login ?: return
        val current = _state.value.of(kind).submissions
        if (current.isBusy()) return
        scope.launch {
            val previous = current.valueOrNull
            updateKind(kind) {
                it.copy(submissions = if (previous != null) LibraryLoad.Ready(previous, refreshing = true) else LibraryLoad.Loading)
            }
            try {
                val list = remote.mySubmissions(kind, token, login)
                updateKind(kind) { it.copy(submissions = LibraryLoad.Ready(list)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                handleAuthFailure(error)
                val reason = error.userMessage()
                updateKind(kind) {
                    it.copy(submissions = if (previous != null) LibraryLoad.Ready(previous, error = reason) else LibraryLoad.Failed(reason))
                }
            }
        }
    }

    suspend fun loadSubmissionDetail(kind: LibraryKind, number: Int): Result<LibrarySubmissionDetail> = runLoad {
        remote.submissionDetail(kind, token() ?: throw signedOut(), number)
    }

    /** 读取投稿分支上的提示词，返回（slug，内容），用于修改后重新提交到同一个合并请求。 */
    suspend fun loadSubmittedPrompt(detail: LibrarySubmissionDetail): Result<Pair<String, PromptDraft>> = runLoad {
        val token = token() ?: throw signedOut()
        val author = _state.value.login?.lowercase() ?: throw signedOut()
        val prefix = "${LibraryKind.Prompts.itemsDir}/$author/"
        val path = detail.paths.firstOrNull { it.startsWith(prefix) && it.endsWith(".md") && '/' !in it.removePrefix(prefix) }
            ?: throw IllegalStateException(text(R.string.maple_library_err_submission_file, "这次投稿里找不到你的提示词文件"))
        val slug = path.removePrefix(prefix).removeSuffix(".md")
        slug to PromptDocument.parse(remote.fetchBranchFile(token, detail, path))
    }

    /** 投稿或更新一条提示词；[existing] 是要重新提交的合并请求。 */
    fun submitPrompt(draft: PromptDraft, slug: String, existing: LibrarySubmissionDetail? = null) {
        val issue = PromptDocument.validate(draft) ?: slugIssue(LibraryKind.Prompts, slug)
        if (issue != null) {
            updateKind(LibraryKind.Prompts) { it.copy(task = LibraryTask.Failed(LibraryAction.Submit, issue)) }
            return
        }
        val updating = isPublishedByMe(LibraryKind.Prompts, slug)
        val title = if (updating) {
            text(R.string.maple_library_pr_update_prompt, "更新提示词：%1\$s", draft.name.trim())
        } else {
            text(R.string.maple_library_pr_new_prompt, "新增提示词：%1\$s", draft.name.trim())
        }
        runSubmit(
            LibraryRemote.SubmitRequest(
                kind = LibraryKind.Prompts,
                slug = slug,
                files = mapOf("" to PromptDocument.render(draft).toByteArray(Charsets.UTF_8)),
                title = title,
                body = requestBody(draft.description, draft.scenario),
                existing = existing,
            ),
            LibraryAction.Submit,
        )
    }

    /** 删除自己已收录的条目；校验通过后自动合并。 */
    fun deletePublished(kind: LibraryKind, item: LibraryItem) {
        val title = when (kind) {
            LibraryKind.Prompts -> text(R.string.maple_library_pr_delete_prompt, "删除提示词：%1\$s", item.name)
            LibraryKind.Skills -> text(R.string.maple_library_pr_delete_skill, "删除 Skill：%1\$s", item.name)
        }
        runSubmit(
            LibraryRemote.SubmitRequest(
                kind = kind,
                slug = item.slug,
                files = emptyMap(),
                title = title,
                body = text(R.string.maple_library_pr_delete_body, "作者删除自己的条目，通过 Maple Code 提交。"),
            ),
            LibraryAction.Delete,
        )
    }

    suspend fun uploadableSkills(): Result<List<SkillIndexEntry>> = runLoad {
        withContext(Dispatchers.IO) {
            SkillRuntime.createIndexService(appContext)
                .listSkillsForManagement(forceRefresh = true)
                .filter { it.source == "user" && it.installed }
                .sortedBy { it.name.lowercase() }
        }
    }

    /** 读取本地 Skill 的元信息，供投稿表单预填。 */
    suspend fun readSkillHeader(entry: SkillIndexEntry): Result<SkillDocument.Header> = runLoad {
        withContext(Dispatchers.IO) {
            SkillDocument.parseHeader(SkillDocument.decodeUtf8(File(entry.skillFilePath).readBytes()))
        }
    }

    /** 上传本地安装的 Skill 目录；SKILL.md 的上传副本写入名称、场景与标签。 */
    fun submitSkill(entry: SkillIndexEntry, metadata: SkillDocument.LibraryMetadata, existing: LibrarySubmissionDetail? = null) {
        if (!beginTask(LibraryKind.Skills, LibraryAction.Submit)) return
        scope.launch {
            try {
                val files = withContext(Dispatchers.IO) { readSkillDirectory(File(entry.rootPath)) }
                val skillMd = files.firstOrNull { it.path == SkillDocument.FILE_NAME }
                    ?: throw LibraryFormatException(text(R.string.maple_library_err_skill_md_missing, "目录里缺少 SKILL.md"))
                val header = SkillDocument.parseHeader(SkillDocument.decodeUtf8(skillMd.bytes))
                val rewritten = SkillDocument.withLibraryMetadata(SkillDocument.decodeUtf8(skillMd.bytes), metadata)
                val upload = files.map {
                    if (it.path == SkillDocument.FILE_NAME) SkillDocument.UploadFile(it.path, rewritten.toByteArray(Charsets.UTF_8)) else it
                }
                SkillDocument.validatePackage(header.name, upload)?.let { throw LibraryFormatException(it) }
                val updating = isPublishedByMe(LibraryKind.Skills, header.name)
                val title = if (updating) {
                    text(R.string.maple_library_pr_update_skill, "更新 Skill：%1\$s", metadata.title.trim())
                } else {
                    text(R.string.maple_library_pr_new_skill, "新增 Skill：%1\$s", metadata.title.trim())
                }
                updateKind(LibraryKind.Skills) { it.copy(task = null) }
                runSubmit(
                    LibraryRemote.SubmitRequest(
                        kind = LibraryKind.Skills,
                        slug = header.name,
                        files = upload.associate { it.path to it.bytes },
                        title = title,
                        body = requestBody(header.description, metadata.scenario),
                        existing = existing,
                    ),
                    LibraryAction.Submit,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failTask(LibraryKind.Skills, LibraryAction.Submit, error)
            }
        }
    }

    fun withdraw(kind: LibraryKind, number: Int) {
        val token = token() ?: return
        if (!beginTask(kind, LibraryAction.Withdraw)) return
        scope.launch {
            try {
                remote.withdraw(kind, token, number)
                updateKind(kind) { it.copy(task = LibraryTask.Succeeded(LibraryAction.Withdraw)) }
                refreshSubmissions(kind)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failTask(kind, LibraryAction.Withdraw, error)
            }
        }
    }

    private fun runSubmit(request: LibraryRemote.SubmitRequest, action: LibraryAction) {
        val kind = request.kind
        val token = token()
        val login = _state.value.login
        if (token == null || login == null) {
            updateKind(kind) { it.copy(task = LibraryTask.Failed(action, signedOut().message.orEmpty())) }
            return
        }
        if (!beginTask(kind, action)) return
        scope.launch {
            try {
                val result = remote.submit(token, login, request) { stage, done, total ->
                    updateKind(kind) { it.copy(task = LibraryTask.Running(action, stage, done, total)) }
                }
                updateKind(kind) { it.copy(task = LibraryTask.Succeeded(action, result.url)) }
                refreshSubmissions(kind)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                handleAuthFailure(error)
                failTask(kind, action, error)
            }
        }
    }

    // ------------------------------------------------------------------ 维护者审核

    private fun refreshReviewPermission(kind: LibraryKind) {
        val token = token() ?: return
        scope.launch {
            val allowed = runCatching { remote.canReview(kind, token) }.getOrDefault(false)
            updateKind(kind) { it.copy(canReview = allowed) }
            if (allowed) refreshReviewQueue(kind)
        }
    }

    fun refreshReviewQueue(kind: LibraryKind) {
        val token = token() ?: return
        if (!_state.value.of(kind).canReview) return
        val current = _state.value.of(kind).reviewQueue
        if (current.isBusy()) return
        scope.launch {
            val previous = current.valueOrNull
            updateKind(kind) {
                it.copy(reviewQueue = if (previous != null) LibraryLoad.Ready(previous, refreshing = true) else LibraryLoad.Loading)
            }
            try {
                val queue = remote.reviewQueue(kind, token)
                updateKind(kind) { it.copy(reviewQueue = LibraryLoad.Ready(queue)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                handleAuthFailure(error)
                val reason = error.userMessage()
                updateKind(kind) {
                    it.copy(reviewQueue = if (previous != null) LibraryLoad.Ready(previous, error = reason) else LibraryLoad.Failed(reason))
                }
            }
        }
    }

    suspend fun loadReviewDetail(kind: LibraryKind, item: LibraryReviewItem): Result<LibraryReviewDetail> = runLoad {
        remote.reviewDetail(kind, token() ?: throw signedOut(), item)
    }

    fun approve(kind: LibraryKind, detail: LibraryReviewDetail) =
        runReview(kind, LibraryAction.Approve) { token -> remote.approve(kind, token, detail) }

    fun sendBack(kind: LibraryKind, item: LibraryReviewItem, note: String) =
        runReview(kind, LibraryAction.SendBack) { token -> remote.sendBack(kind, token, item, note.trim()) }

    fun closeReview(kind: LibraryKind, item: LibraryReviewItem, note: String) =
        runReview(kind, LibraryAction.Close) { token -> remote.close(kind, token, item, note.trim()) }

    private fun runReview(kind: LibraryKind, action: LibraryAction, block: suspend (String) -> Unit) {
        val token = token() ?: return
        if (!beginTask(kind, action)) return
        scope.launch {
            try {
                block(token)
                updateKind(kind) { it.copy(task = LibraryTask.Succeeded(action)) }
                refreshReviewQueue(kind)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                handleAuthFailure(error)
                failTask(kind, action, error)
            }
        }
    }

    fun clearTask(kind: LibraryKind) {
        if (_state.value.of(kind).task is LibraryTask.Running) return
        updateKind(kind) { it.copy(task = null) }
    }

    // ------------------------------------------------------------------ 工具

    fun isPublishedByMe(kind: LibraryKind, slug: String): Boolean {
        val login = _state.value.login?.lowercase() ?: return false
        return _state.value.of(kind).index.valueOrNull?.items?.any { it.author == login && it.slug == slug } == true
    }

    private fun beginTask(kind: LibraryKind, action: LibraryAction): Boolean {
        var started = false
        _state.update { current ->
            started = false
            if (current.of(kind).task is LibraryTask.Running) return@update current
            started = true
            val next = current.of(kind).copy(task = LibraryTask.Running(action))
            when (kind) {
                LibraryKind.Prompts -> current.copy(prompts = next)
                LibraryKind.Skills -> current.copy(skills = next)
            }
        }
        return started
    }

    private fun failTask(kind: LibraryKind, action: LibraryAction, error: Exception) {
        updateKind(kind) { it.copy(task = LibraryTask.Failed(action, error.userMessage())) }
    }

    /** 令牌被撤销或过期时退回未连接状态，避免之后每个请求都失败。 */
    private fun handleAuthFailure(error: Exception) {
        if (error is GitHubException && error.status == 401) {
            scope.launch {
                withContext(Dispatchers.IO) { credentials.clear() }
                _state.update { it.copy(account = GitHubAccountState.SignedOut(error.message)) }
            }
        }
    }

    /** 文件名不合规时的说明，表单提交前先用它校验。 */
    fun slugIssue(kind: LibraryKind, slug: String): String? {
        val valid = when (kind) {
            LibraryKind.Prompts -> PromptSlugRegex.matches(slug)
            LibraryKind.Skills -> SkillDocument.isValidName(slug)
        }
        return if (valid) null else text(R.string.maple_library_err_slug, "文件名只用小写字母、数字和连字符，2–48 位，以字母或数字开头")
    }

    private fun requestBody(description: String, scenario: LibraryScenario): String = buildString {
        append(description.trim())
        append("\n\n")
        append(text(R.string.maple_library_pr_body_scenario, "- 场景：%1\$s", AppStrings.get(scenario.labelRes, scenario.key)))
        append('\n')
        append(text(R.string.maple_library_pr_body_footer, "- 通过 Maple Code 提交，同意以 CC0 1.0 协议公开。"))
    }

    private fun readCachedIndex(kind: LibraryKind): LibraryIndex? = runCatching {
        val file = File(directory, "index_${kind.itemsDir}.json")
        if (!file.isFile) return null
        LibraryJson.decodeFromString(LibraryIndex.serializer(), file.readText())
    }.getOrNull()

    private fun writeCachedIndex(kind: LibraryKind, index: LibraryIndex) {
        runCatching {
            directory.mkdirs()
            File(directory, "index_${kind.itemsDir}.json").writeText(LibraryJson.encodeToString(LibraryIndex.serializer(), index))
        }
    }

    private fun writeSkillArchive(slug: String, files: List<SkillDocument.UploadFile>): File {
        val cache = File(appContext.cacheDir, "library").apply { mkdirs() }
        val archive = File(cache, "skill-$slug.zip")
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            files.forEach { file ->
                zip.putNextEntry(ZipEntry("$slug/${file.path}"))
                zip.write(file.bytes)
                zip.closeEntry()
            }
        }
        return archive
    }

    /** 读取本地 Skill 目录：跳过以点开头的文件，遇到符号链接或超出限制时给出原因。 */
    private fun readSkillDirectory(root: File): List<SkillDocument.UploadFile> {
        val result = mutableListOf<SkillDocument.UploadFile>()
        fun walk(dir: File, prefix: String, depth: Int) {
            val children = dir.listFiles()?.sortedBy { it.name }
                ?: throw LibraryFormatException(text(R.string.maple_library_err_skill_read, "无法读取 Skill 目录"))
            children.forEach { child ->
                if (child.name.startsWith(".")) return@forEach
                val relative = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (Files.isSymbolicLink(child.toPath())) {
                    throw LibraryFormatException(
                        text(R.string.maple_library_err_skill_symlink, "%1\$s 是符号链接，Skill 只能包含普通文件", relative),
                    )
                }
                when {
                    child.isDirectory -> {
                        if (depth + 1 >= SkillDocument.DEPTH_MAX) {
                            throw LibraryFormatException(
                                text(
                                    R.string.maple_library_err_skill_file_name,
                                    "文件名 %1\$s 不合规：只用字母、数字、点、下划线和连字符，不以点开头，目录不超过 %2\$d 层",
                                    relative,
                                    SkillDocument.DEPTH_MAX,
                                ),
                            )
                        }
                        walk(child, relative, depth + 1)
                    }
                    child.isFile -> {
                        if (child.length() > SkillDocument.FILE_BYTES_MAX) {
                            throw LibraryFormatException(
                                text(
                                    R.string.maple_library_err_skill_file_too_large,
                                    "%1\$s 超过 %2\$d KB",
                                    relative,
                                    SkillDocument.FILE_BYTES_MAX / 1024,
                                ),
                            )
                        }
                        result += SkillDocument.UploadFile(relative, child.readBytes())
                        if (result.size > SkillDocument.FILES_MAX) {
                            throw LibraryFormatException(
                                text(
                                    R.string.maple_library_err_skill_too_many_files,
                                    "一个 Skill 最多 %1\$d 个文件（现在 %2\$d 个）",
                                    SkillDocument.FILES_MAX,
                                    result.size,
                                ),
                            )
                        }
                    }
                }
            }
        }
        walk(root, "", 0)
        return result
    }

    private suspend fun <T> runLoad(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        handleAuthFailure(error)
        Result.failure(IllegalStateException(error.userMessage(), error))
    }

    private fun notLoaded() = IllegalStateException(text(R.string.maple_library_err_index_missing, "库的列表还没有加载，请先刷新"))

    private fun signedOut() = IllegalStateException(text(R.string.maple_library_err_signed_out, "请先连接 GitHub 账号"))

    private fun Throwable.userMessage(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

    companion object {
        private const val BODY_CACHE_MAX = 64
        private val PromptSlugRegex = Regex("^[a-z0-9][a-z0-9-]{1,47}$")

        @Volatile
        private var instance: CommunityLibraryStore? = null

        fun get(context: Context): CommunityLibraryStore =
            instance ?: synchronized(this) {
                instance ?: CommunityLibraryStore(context).also { instance = it }
            }

        /** 由名称推一个默认文件名：取其中的英文与数字，没有时用时间。 */
        fun suggestSlug(name: String): String {
            val ascii = name.lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(40)
                .trim('-')
            return if (ascii.length >= 2) ascii else "prompt-${System.currentTimeMillis().toString(36)}"
        }
    }
}

private fun text(@StringRes resId: Int, fallback: String, vararg args: Any): String = AppStrings.get(resId, fallback, *args)
