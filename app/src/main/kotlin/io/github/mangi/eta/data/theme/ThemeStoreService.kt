package io.github.mangi.eta.data.theme

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import java.io.File
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 主题商店入口：应用级单例，下载在自己的作用域里运行，离开页面不中断。 */
object ThemeStore {
    @Volatile
    private var instance: ThemeStoreService? = null

    /** 只读已完成初始化的实例；界面首帧不等待构造锁或存储读取。 */
    fun cached(): ThemeStoreService? = instance

    fun get(context: Context): ThemeStoreService = instance ?: synchronized(this) {
        instance ?: DefaultThemeStoreService(context.applicationContext).also { instance = it }
    }
}

/** `filesDir/themes/catalogs/<sha>.json`：上次成功拉取的规范化目录。 */
@Serializable
internal data class ThemeCatalogCache(
    val sourceId: String,
    val fetchedAt: Long,
    val themes: List<StoreTheme>,
)

internal class DefaultThemeStoreService(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val probe: ThemeMediaProbe = AndroidThemeMedia,
    private val clock: () -> Long = System::currentTimeMillis,
    networkClient: okhttp3.OkHttpClient? = null,
) : ThemeStoreService {
    private val root = File(context.filesDir, "themes")
    private val sourcesFile = File(root, "sources.json")
    private val activeFile = File(root, "active.json")
    private val catalogRoot = File(root, "catalogs")
    private val importRoot = File(root, "imports")
    private val previewRoot = File(context.cacheDir, "theme_previews")

    private val installer = ThemeInstaller(root, probe, clock)

    private val mainland = io.github.mangi.eta.core.DownloadSources.isMainlandRegion() && !isVpnActive(context)
    private val sukisuBases = ThemeSources.sukisuMirrorBases(mainland)
    private val sukisuBaseUrls = sukisuBases.mapNotNull { it.toHttpUrlOrNull() }
    private val builtIns = ThemeSources.builtIns(mainland)

    private val client = networkClient ?: AgentHttpClient.client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val access = SukisuDeviceAccess(SharedPreferencesCredentialStore(context))
    private val http = ThemeHttp(client, access, ::tokenBaseFor)
    private val downloader = ThemeDownloader(http, File(root, "downloads"))

    /** 来源配置与 active.json 的读改写串行化。 */
    private val configLock = Mutex()
    private val stateLock = Mutex()
    private val installLock = Mutex()
    private val previewPermits = Semaphore(4)
    private val previewTrimLock = Any()

    @Volatile
    private var sourcesConfig: ThemeSourcesFile = readSourcesFile()

    private val _sources = MutableStateFlow(builtIns + sourcesConfig.custom.map { it.source })
    override val sources: StateFlow<List<ThemeSource>> = _sources.asStateFlow()

    private val _selected = MutableStateFlow(
        sourcesConfig.selected.takeIf { id -> _sources.value.any { it.id == id } } ?: ThemeSource.FINASU_ID,
    )
    override val selectedSourceId: StateFlow<String> = _selected.asStateFlow()

    private val _catalog = MutableStateFlow<ThemeCatalogState>(ThemeCatalogState.Loading(_selected.value))
    override val catalog: StateFlow<ThemeCatalogState> = _catalog.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, ThemeDownloadState>>(emptyMap())
    override val downloads: StateFlow<Map<String, ThemeDownloadState>> = _downloads.asStateFlow()

    private val _installed = MutableStateFlow<List<InstalledTheme>>(emptyList())
    override val installed: StateFlow<List<InstalledTheme>> = _installed.asStateFlow()

    // 后台构造服务时完整恢复，再向界面发布已准备好的实例。
    private val _active = MutableStateFlow(restoreActive())
    override val active: StateFlow<ThemeRuntime?> = _active.asStateFlow()

    private val catalogLock = Any()
    private var catalogJob: Job? = null

    private val queueLock = Any()
    private val queue = ArrayDeque<StoreTheme>()
    private var worker: Job? = null
    private var currentKey: String? = null
    private var currentJob: Job? = null

    private val initialLoad = scope.launch {
        installLock.withLock {
            // 暂存目录只在持锁安装时存在；导入临时文件只清理明显过期的。
            runCatching { installer.cleanLeftovers() }
            runCatching {
                importRoot.listFiles()?.filter { clock() - it.lastModified() > STALE_IMPORT_MILLIS }?.forEach { it.delete() }
            }
            runCatching { downloader.pruneStale(STALE_DOWNLOAD_MILLIS, clock()) }
            reloadInstalled()
        }
    }

    // ---- 来源 ----

    override suspend fun selectSource(id: String) {
        withContext(Dispatchers.IO) {
            if (_sources.value.none { it.id == id }) throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, id)
            configLock.withLock {
                val updated = sourcesConfig.copy(selected = id)
                writeSourcesFile(updated)
                sourcesConfig = updated
            }
            _selected.value = id
        }
        refreshCatalog()
    }

    override suspend fun addCustomSource(name: String, url: String): ThemeSource = withContext(Dispatchers.IO) {
        val parsed = ThemeSources.validateCustomUrl(url)
        val normalized = parsed.toString()
        val displayName = name.trim().ifEmpty { parsed.host }
        checkDuplicate(displayName, normalized)

        val id = ThemeSources.customId(normalized)
        var deviceAccess = false
        // 先不带令牌请求；只有站点明确回答 401 才走设备访问流程。
        var fetched = http.get(normalized, mapOf("Accept" to "application/json"), autoToken = false) { response ->
            if (response.code == 401) {
                null
            } else {
                ThemeHttp.requireSuccess(response)
                readCatalogText(response.body.byteStream()) to response.request.url.toString()
            }
        }
        if (fetched == null) {
            val base = ThemeSources.sukisuBaseFor(parsed)
            fetched = http.get(normalized, mapOf("Accept" to "application/json"), tokenBase = base) { response ->
                if (response.code == 401 || response.code == 403) {
                    throw ThemeStoreException(ThemeFailureReason.ACCESS_DENIED, "HTTP ${response.code}")
                }
                ThemeHttp.requireSuccess(response)
                readCatalogText(response.body.byteStream()) to response.request.url.toString()
            }
            deviceAccess = true
        }
        val (text, finalUrl) = fetched
        val dialect = ThemeCatalogParser.detectDialect(text)
        val themes = ThemeCatalogParser.parse(text, dialect, id, finalUrl)
        val source = ThemeSource(
            id = id,
            name = displayName,
            dialect = dialect,
            urls = listOf(normalized),
            builtIn = false,
            homepage = null,
        )
        configLock.withLock {
            checkDuplicate(displayName, normalized)
            val updated = sourcesConfig.copy(custom = sourcesConfig.custom + CustomThemeSource(source, deviceAccess))
            writeSourcesFile(updated)
            sourcesConfig = updated
            _sources.value = builtIns + updated.custom.map { it.source }
        }
        runCatching { writeCatalogCache(ThemeCatalogCache(id, clock(), themes)) }
        source
    }

    override suspend fun removeCustomSource(id: String) {
        var reselect = false
        withContext(Dispatchers.IO) {
            val removed = configLock.withLock {
                val target = sourcesConfig.custom.firstOrNull { it.source.id == id } ?: return@withLock null
                val selected = if (sourcesConfig.selected == id) ThemeSource.FINASU_ID else sourcesConfig.selected
                val updated = sourcesConfig.copy(selected = selected, custom = sourcesConfig.custom - target)
                writeSourcesFile(updated)
                sourcesConfig = updated
                _sources.value = builtIns + updated.custom.map { it.source }
                target
            } ?: return@withContext
            catalogCacheFile(id).delete()
            if (removed.deviceAccess) {
                removed.source.urls.firstOrNull()?.toHttpUrlOrNull()?.let { access.forget(ThemeSources.sukisuBaseFor(it)) }
            }
            if (_selected.value == id) {
                _selected.value = ThemeSource.FINASU_ID
                reselect = true
            }
        }
        if (reselect) refreshCatalog()
    }

    private fun checkDuplicate(name: String, url: String) {
        val all = _sources.value
        if (all.any { source -> source.urls.any { it.trimEnd('/') == url.trimEnd('/') } }) {
            throw ThemeStoreException(ThemeFailureReason.SOURCE_DUPLICATE, url)
        }
        if (all.any { it.name.trim().equals(name, ignoreCase = true) }) {
            throw ThemeStoreException(ThemeFailureReason.SOURCE_DUPLICATE, name)
        }
    }

    /** 该地址需要 SukiSU 令牌时返回令牌站点根（内置镜像或曾要求令牌的自定义来源），只按同源匹配。 */
    private fun tokenBaseFor(url: HttpUrl): String? {
        sukisuBaseUrls.firstOrNull { ThemeCatalogParser.sameOrigin(it, url) }?.let { return it.toString() }
        return sourcesConfig.custom.asSequence()
            .filter { it.deviceAccess }
            .mapNotNull { it.source.urls.firstOrNull()?.toHttpUrlOrNull() }
            .firstOrNull { ThemeCatalogParser.sameOrigin(it, url) }
            ?.let(ThemeSources::sukisuBaseFor)
    }

    // ---- 目录 ----

    override fun refreshCatalog() {
        val sourceId = _selected.value
        val source = _sources.value.firstOrNull { it.id == sourceId } ?: builtIns.first()
        synchronized(catalogLock) {
            catalogJob?.cancel()
            catalogJob = scope.launch {
                val cached = readCatalogCache(source.id)
                _catalog.value = ThemeCatalogState.Loading(source.id, cached?.themes.orEmpty())
                try {
                    val themes = fetchCatalog(source)
                    val now = clock()
                    runCatching { writeCatalogCache(ThemeCatalogCache(source.id, now, themes)) }
                    _catalog.value = ThemeCatalogState.Loaded(source.id, themes, now)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    val failure = error.toThemeFailure()
                    _catalog.value = if (cached != null) {
                        ThemeCatalogState.Loaded(source.id, cached.themes, cached.fetchedAt, fromCache = true, failure = failure)
                    } else {
                        ThemeCatalogState.Failed(source.id, failure)
                    }
                }
            }
        }
    }

    private suspend fun fetchCatalog(source: ThemeSource): List<StoreTheme> {
        var failure: ThemeStoreException? = null
        val mirrors = if (source.id == ThemeSource.SUKISU_NOVA_ID) sukisuBases else emptyList()
        for (url in source.urls) {
            currentCoroutineContext().ensureActive()
            try {
                return http.get(url, mapOf("Accept" to "application/json")) { response ->
                    ThemeHttp.requireSuccess(response)
                    val text = readCatalogText(response.body.byteStream())
                    ThemeCatalogParser.parse(text, source.dialect, source.id, response.request.url.toString(), mirrors)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                val mapped = error.toThemeFailure()
                failure = mapped
                // 连接、超时、服务器错误时换下一个镜像；维护、格式错误等结论在各镜像上相同。
                if (mapped.reason !in MIRROR_RETRY_REASONS) throw mapped
            }
        }
        throw failure ?: ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "No catalog URL")
    }

    private fun readCatalogText(input: java.io.InputStream): String =
        input.use { ThemeFiles.readLimited(it, MAX_CATALOG_BYTES).toString(Charsets.UTF_8) }

    private fun catalogCacheFile(sourceId: String) = File(catalogRoot, "${ThemeHash.short(sourceId)}.json")

    private fun readCatalogCache(sourceId: String): ThemeCatalogCache? =
        ThemeFiles.readTextOrNull(catalogCacheFile(sourceId), MAX_CATALOG_BYTES * 2)?.let { text ->
            runCatching { ThemeJson.decodeFromString(ThemeCatalogCache.serializer(), text) }.getOrNull()
        }?.takeIf { it.sourceId == sourceId }

    private fun writeCatalogCache(cache: ThemeCatalogCache) = storageStep {
        ThemeFiles.writeTextAtomically(
            catalogCacheFile(cache.sourceId),
            ThemeJson.encodeToString(ThemeCatalogCache.serializer(), cache),
        )
    }

    // ---- 预览 ----

    override suspend fun previewFile(url: String): File? = withContext(Dispatchers.IO) {
        val parsed = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return@withContext null
        val target = File(previewRoot, ThemeHash.sha256Hex(parsed.toString()))
        if (target.isFile && target.length() > 0) {
            target.setLastModified(clock())
            return@withContext target
        }
        try {
            previewPermits.withPermit {
                if (target.isFile && target.length() > 0) return@withPermit target
                ThemeFiles.ensureDirectory(previewRoot)
                val temp = File(previewRoot, "${target.name}.${UUID.randomUUID()}.tmp")
                try {
                    http.get(parsed.toString()) { response ->
                        ThemeHttp.requireSuccess(response)
                        response.body.byteStream().use { input ->
                            temp.outputStream().use { output ->
                                val buffer = ByteArray(32 * 1024)
                                var total = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    total += read
                                    if (total > MAX_PREVIEW_BYTES) {
                                        throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Preview too large")
                                    }
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                    if (temp.length() == 0L || !temp.renameTo(target)) return@withPermit null
                } finally {
                    temp.delete()
                }
                trimPreviewCache(target)
                target
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
    }

    private fun trimPreviewCache(keep: File) {
        synchronized(previewTrimLock) {
            val files = previewRoot.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_PREVIEW_CACHE_BYTES) return
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= MAX_PREVIEW_CACHE_BYTES) break
                if (file == keep) continue
                val length = file.length()
                if (file.delete()) total -= length
            }
        }
    }

    // ---- 下载 ----

    override fun download(theme: StoreTheme) {
        synchronized(queueLock) {
            val state = _downloads.value[theme.key]
            if (state != null && state !is ThemeDownloadState.Failed) return
            if (queue.any { it.key == theme.key } || currentKey == theme.key) return
            queue.addLast(theme)
            _downloads.update { it + (theme.key to ThemeDownloadState.Queued) }
            if (worker?.isActive != true) {
                // 先发布 Job，再启动；立即执行的调度器也不会把已完成的 worker 留在字段里。
                val nextWorker = scope.launch(start = CoroutineStart.LAZY) { drainQueue() }
                worker = nextWorker
                nextWorker.start()
            }
        }
    }

    private suspend fun drainQueue() {
        while (true) {
            val (theme, job) = synchronized(queueLock) {
                val next = queue.removeFirstOrNull()
                if (next == null) {
                    worker = null
                    currentKey = null
                    currentJob = null
                    return
                }
                val job = scope.launch { runDownload(next) }
                currentKey = next.key
                currentJob = job
                next to job
            }
            job.join()
            synchronized(queueLock) {
                if (currentKey == theme.key) {
                    currentKey = null
                    currentJob = null
                }
            }
        }
    }

    private suspend fun runDownload(theme: StoreTheme) {
        val key = theme.key
        var lastPublish = 0L
        try {
            _downloads.update { it + (key to ThemeDownloadState.Downloading(0, theme.sizeBytes ?: -1)) }
            val dialect = _sources.value.firstOrNull { it.id == theme.sourceId }?.dialect
            val maxBytes = dialect?.let(ThemeContainer::maxPackageBytes) ?: ThemeContainer.maxAnyPackageBytes
            val file = downloader.download(theme, maxBytes) { done, total, verifying ->
                if (verifying) {
                    _downloads.update { it + (key to ThemeDownloadState.Verifying) }
                    return@download
                }
                val now = clock()
                // 限制在约 10 次/秒；完成那一刻总是发出。
                if (now - lastPublish >= PROGRESS_INTERVAL_MILLIS || (total > 0 && done >= total)) {
                    lastPublish = now
                    _downloads.update { it + (key to ThemeDownloadState.Downloading(done, total)) }
                }
            }
            _downloads.update { it + (key to ThemeDownloadState.Installing) }
            val preview = theme.previewUrl?.let { previewFile(it) }
            val installed = installLock.withLock {
                val active = currentCoroutineContext()
                installer.install(
                    file,
                    ThemeInstallRequest(
                        id = key,
                        sourceId = theme.sourceId,
                        storeKey = key,
                        storeEntryId = theme.id,
                        name = theme.name,
                        author = theme.author,
                        version = theme.version,
                        description = theme.description,
                        storePreview = preview,
                    ),
                ) { active.isActive }
            }
            downloader.discard(key)
            publishInstalled(installed)
            _downloads.update { it - key }
        } catch (error: CancellationException) {
            downloader.discard(key)
            _downloads.update { it - key }
            throw error
        } catch (error: Throwable) {
            val failure = error.toThemeFailure()
            // 校验失败或包损坏时不保留续传文件，下次从头下载。
            if (failure.reason != ThemeFailureReason.NETWORK && failure.reason != ThemeFailureReason.TIMEOUT) {
                downloader.discard(key)
            }
            _downloads.update { it + (key to ThemeDownloadState.Failed(failure)) }
        }
    }

    override fun cancelDownload(key: String) {
        synchronized(queueLock) {
            if (queue.removeAll { it.key == key }) {
                _downloads.update { it - key }
            }
            if (currentKey == key) currentJob?.cancel()
        }
    }

    override fun dismissDownloadFailure(key: String) {
        _downloads.update { states -> if (states[key] is ThemeDownloadState.Failed) states - key else states }
    }

    override fun installedFor(theme: StoreTheme): InstalledTheme? =
        _installed.value.firstOrNull { it.manifest.sourceId == theme.sourceId && it.manifest.storeKey == theme.key }

    override suspend fun activeForSync(): ThemeRuntime? = withContext(Dispatchers.IO) {
        initialLoad.join()
        var current = _active.value
        while (current != null) {
            currentCoroutineContext().ensureActive()
            val manifest = current.manifest
            val sourceId = manifest.sourceId ?: return@withContext current
            val key = manifest.storeKey ?: return@withContext current
            if (!manifest.storeEntryId.isNullOrBlank()) return@withContext current
            val migrated = try {
                val installed = _installed.value.firstOrNull { it.id == manifest.id }
                    ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, manifest.id)
                val cached = readCatalogCache(sourceId)?.themes.orEmpty()
                val entryId = legacyEntryId(sourceId, key, cached, manifest.version) ?: run {
                    val source = _sources.value.firstOrNull { it.id == sourceId }
                        ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, sourceId)
                    legacyEntryId(sourceId, key, fetchCatalog(source), manifest.version)
                } ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, key)
                bindStoreEntryId(installed, entryId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ThemeStoreException) {
                // 旧本机索引补齐失败不阻断云端恢复；实际应用远端主题仍严格校验。
                false
            }
            if (!migrated && _active.value?.manifest?.id == manifest.id) return@withContext _active.value
            // 用户在查目录期间换了主题时，重新读取，不把先前主题重新发布为当前主题。
            current = _active.value
        }
        null
    }

    override suspend fun ensureInstalled(sourceId: String, storeKey: String, entryId: String?): InstalledTheme =
        withContext(Dispatchers.IO) {
            initialLoad.join()
            val local = _installed.value.firstOrNull {
                it.manifest.sourceId == sourceId && it.manifest.storeKey == storeKey
            }
            val requestedId = entryId?.takeIf { it.isNotBlank() }
            if (local != null && !local.manifest.storeEntryId.isNullOrBlank() &&
                (requestedId == null || requestedId == local.manifest.storeEntryId)) return@withContext local
            val cached = readCatalogCache(sourceId)?.themes.orEmpty()
            val fixedId = requestedId
                ?: local?.manifest?.storeEntryId?.takeIf { it.isNotBlank() }
                ?: legacyEntryId(sourceId, storeKey, cached, local?.manifest?.version)
            if (local != null && (fixedId == null || local.manifest.storeEntryId == fixedId)) {
                return@withContext local
            }
            if (local != null && local.manifest.storeEntryId.isNullOrBlank() &&
                legacyEntryId(sourceId, storeKey, cached, local.manifest.version) == fixedId && fixedId != null) {
                return@withContext bindStoreEntryId(local, fixedId)
            }
            val source = _sources.value.firstOrNull { it.id == sourceId }
                ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, sourceId)
            val themes = fetchCatalog(source)
            val resolvedId = fixedId ?: legacyEntryId(sourceId, storeKey, themes, local?.manifest?.version)
            val match = if (resolvedId != null) {
                themes.singleOrNull { it.sourceId == sourceId && it.id == resolvedId }
            } else {
                themes.singleOrNull { it.sourceId == sourceId && it.key == storeKey }
            }
                ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, storeKey)
            installedFor(match)?.let {
                return@withContext if (it.manifest.storeEntryId.isNullOrBlank()) bindStoreEntryId(it, match.id) else it
            }
            download(match)
            val final = downloads.first { it[match.key] == null || it[match.key] is ThemeDownloadState.Failed }
            (final[match.key] as? ThemeDownloadState.Failed)?.let { throw it.failure }
            installedFor(match) ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, match.key)
        }

    /** 只接受同来源的精确 key；旧包版本可重算 key，但不使用名称或作者猜测。 */
    private fun legacyEntryId(sourceId: String, key: String, themes: List<StoreTheme>, version: String?): String? {
        val sourceThemes = themes.filter { it.sourceId == sourceId }
        val exact = sourceThemes.filter { it.key == key }.map { it.id }.distinct()
        if (exact.isNotEmpty()) return exact.singleOrNull()
        if (version == null) return null
        return sourceThemes.filter { theme ->
            listOf(theme.sha256, null).distinct().any { sha ->
                ThemeCatalogParser.storeKey(sourceId, theme.id, version, sha) == key
            }
        }.map { it.id }.distinct().singleOrNull()
    }

    private suspend fun bindStoreEntryId(theme: InstalledTheme, entryId: String): InstalledTheme = stateLock.withLock {
        val updated = installLock.withLock install@{
            val current = installer.directory(theme.id)?.let(installer::load)
                ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, theme.id)
            if (current.manifest.sourceId != theme.manifest.sourceId || current.manifest.storeKey != theme.manifest.storeKey) {
                throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, theme.id)
            }
            if (!current.manifest.storeEntryId.isNullOrBlank()) return@install current
            val manifest = current.manifest.copy(storeEntryId = entryId)
            storageStep {
                ThemeFiles.writeTextAtomically(File(current.directory, ThemeInstaller.MANIFEST),
                    ThemeJson.encodeToString(ThemeManifest.serializer(), manifest))
            }
            current.copy(manifest = manifest)
        }
        _installed.update { list -> list.map { if (it.id == updated.id) updated else it } }
        _active.update { active ->
            if (active?.manifest?.id == updated.id) active.copy(manifest = updated.manifest) else active
        }
        updated
    }

    // ---- 导入 ----

    override suspend fun importPackage(uri: Uri): InstalledTheme = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        ThemeFiles.ensureDirectory(importRoot)
        val temp = File(importRoot, "${UUID.randomUUID()}.tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = try {
                resolver.openInputStream(uri)
            } catch (error: Exception) {
                throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, error.detailText(), error)
            } ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, "Cannot open $uri")
            input.use { source ->
                storageStep {
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > ThemeContainer.maxAnyPackageBytes) {
                                throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Package exceeds limit")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (temp.length() == 0L) throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Empty file")
            val id = "local-" + with(ThemeHash) { digest.digest().toHex() }.take(16)
            val active = currentCoroutineContext()
            val installed = installLock.withLock {
                installer.install(
                    temp,
                    ThemeInstallRequest(
                        id = id,
                        fallbackName = displayName?.substringBeforeLast('.')?.trim(),
                    ),
                ) { active.isActive }
            }
            publishInstalled(installed)
            installed
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            throw error.toPackageFailure()
        } finally {
            temp.delete()
        }
    }

    private suspend fun publishInstalled(theme: InstalledTheme) {
        _installed.update { list -> listOf(theme) + list.filterNot { it.id == theme.id } }
        // 重新安装正在使用的主题：刷新运行时清单与目录。
        stateLock.withLock {
            val current = _active.value ?: return@withLock
            if (current.manifest.id == theme.id) {
                _active.value = current.copy(
                    manifest = theme.manifest,
                    directory = theme.directory,
                    parts = current.parts intersect theme.manifest.parts,
                )
            }
        }
    }

    private fun reloadInstalled() {
        val all = installer.loadAll()
        _installed.value = all
        val current = _active.value
        if (current != null && all.none { it.id == current.manifest.id }) {
            scope.launch {
                stateLock.withLock {
                    if (_active.value?.manifest?.id == current.manifest.id) {
                        activeFile.delete()
                        _active.value = null
                    }
                }
            }
        }
    }

    // ---- 应用 ----

    override suspend fun apply(themeId: String, parts: Set<ThemePart>): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock {
            val directory = installer.directory(themeId)
                ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, themeId)
            val installed = installer.load(directory)
                ?: throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, themeId)
            val manifest = installed.manifest
            val chosen = parts intersect manifest.parts
            val previous = readActiveRecord()
            val snapshot = previous?.snapshot ?: ThemeColorSnapshot.of(AppearanceSettingsRepository.settings())
            val adjustments = previous?.takeIf { it.themeId == themeId }?.adjustments ?: ThemeAdjustments()
            val record = ActiveThemeRecord(themeId, chosen, adjustments, snapshot, schema = ActiveThemeRecord.SCHEMA)
            writeActiveRecord(record)
            if (ThemePart.COLORS in chosen || ThemePart.DARK_MODE in chosen) {
                AppearanceSettingsRepository.update { ThemeApplyRules.applyToSettings(it, manifest, chosen) }
            }
            _active.value = ThemeRuntime(manifest, directory, chosen, adjustments)
        }
    }

    override suspend fun clearActive(restoreColors: Boolean): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock { clearActiveLocked(restoreColors) }
    }

    private suspend fun clearActiveLocked(restoreColors: Boolean) {
        val record = readActiveRecord()
        storageStep { if (activeFile.exists() && !activeFile.delete()) throw java.io.IOException("Cannot remove active.json") }
        _active.value = null
        val snapshot = record?.snapshot
        if (restoreColors && snapshot != null) {
            AppearanceSettingsRepository.update { snapshot.restore(it) }
        }
    }

    override suspend fun updateAdjustments(
        transform: (ThemeAdjustments) -> ThemeAdjustments,
    ): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock {
            val current = _active.value ?: return@withLock
            val record = readActiveRecord()
                ?: ActiveThemeRecord(current.manifest.id, current.parts, current.adjustments, schema = ActiveThemeRecord.SCHEMA)
            val adjusted = ThemeApplyRules.sanitize(transform(record.adjustments))
            writeActiveRecord(record.copy(adjustments = adjusted))
            _active.value = current.copy(adjustments = adjusted)
        }
    }

    override suspend fun deleteInstalled(themeId: String): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock {
            if (_active.value?.manifest?.id == themeId || readActiveRecord()?.themeId == themeId) {
                clearActiveLocked(restoreColors = false)
            }
            installLock.withLock { installer.delete(themeId) }
            _installed.update { list -> list.filterNot { it.id == themeId } }
        }
    }

    // ---- 持久化 ----

    private fun readSourcesFile(): ThemeSourcesFile =
        ThemeFiles.readTextOrNull(sourcesFile, 1024 * 1024)?.let { text ->
            runCatching { ThemeJson.decodeFromString(ThemeSourcesFile.serializer(), text) }.getOrNull()
        }?.let { file ->
            // 只保留合法的自定义来源，内置 id 不允许被覆盖。
            file.copy(
                custom = file.custom.filter { custom ->
                    !custom.source.builtIn &&
                        custom.source.id != ThemeSource.FINASU_ID &&
                        custom.source.id != ThemeSource.SUKISU_NOVA_ID &&
                        custom.source.urls.isNotEmpty() &&
                        custom.source.urls.all { url -> url.toHttpUrlOrNull()?.isHttps == true }
                }.distinctBy { it.source.id },
            )
        } ?: ThemeSourcesFile()

    private fun writeSourcesFile(file: ThemeSourcesFile) = storageStep {
        ThemeFiles.writeTextAtomically(sourcesFile, ThemeJson.encodeToString(ThemeSourcesFile.serializer(), file))
    }

    private fun readActiveRecord(): ActiveThemeRecord? =
        ThemeFiles.readTextOrNull(activeFile, 256 * 1024)?.let { text ->
            runCatching { ThemeJson.decodeFromString(ActiveThemeRecord.serializer(), text) }.getOrNull()
        }

    private fun writeActiveRecord(record: ActiveThemeRecord) = storageStep {
        ThemeFiles.writeTextAtomically(activeFile, ThemeJson.encodeToString(ActiveThemeRecord.serializer(), record))
    }

    private fun restoreActive(): ThemeRuntime? = runCatching {
        val record = readActiveRecord() ?: return@runCatching null
        val directory = installer.directory(record.themeId)
        val manifest = directory?.let { dir ->
            ThemeFiles.readTextOrNull(File(dir, ThemeInstaller.MANIFEST), 4L * 1024 * 1024)?.let {
                runCatching { ThemeJson.decodeFromString(ThemeManifest.serializer(), it) }.getOrNull()
            }?.let { ThemeManifestUpgrade.upgrade(it, dir) }
        }
        if (directory == null || manifest == null) {
            // 主题目录已不在：停用记录作废（颜色保持当前设置）。
            activeFile.delete()
            return@runCatching null
        }
        // 支持背景音乐之前应用的主题：补上音乐这一部分；播放与否仍按主题默认和“当前主题”里的开关。
        var parts = record.parts
        if (record.schema < ActiveThemeRecord.SCHEMA) {
            if (ThemePart.MUSIC in manifest.parts) parts = parts + ThemePart.MUSIC
            runCatching { writeActiveRecord(record.copy(parts = parts, schema = ActiveThemeRecord.SCHEMA)) }
        }
        ThemeRuntime(
            manifest = manifest,
            directory = directory,
            parts = parts intersect manifest.parts,
            adjustments = ThemeApplyRules.sanitize(record.adjustments),
        )
    }.getOrNull()

    private companion object {
        const val MAX_CATALOG_BYTES = 16L * 1024 * 1024
        const val MAX_PREVIEW_BYTES = 16L * 1024 * 1024
        const val MAX_PREVIEW_CACHE_BYTES = 96L * 1024 * 1024
        const val PROGRESS_INTERVAL_MILLIS = 100L
        const val STALE_DOWNLOAD_MILLIS = 7L * 24 * 60 * 60 * 1000
        const val STALE_IMPORT_MILLIS = 60L * 60 * 1000

        val MIRROR_RETRY_REASONS = setOf(
            ThemeFailureReason.NETWORK,
            ThemeFailureReason.TIMEOUT,
            ThemeFailureReason.HTTP,
            ThemeFailureReason.ACCESS_DENIED,
        )

        /** 走 VPN 或代理时出口不在设备所在地区，SukiSU 镜像按国际优先排序。 */
        fun isVpnActive(context: Context): Boolean {
            val viaManager = runCatching {
                val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
                val network = manager.activeNetwork ?: return@runCatching false
                val capabilities = manager.getNetworkCapabilities(network)
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ||
                    manager.getLinkProperties(network)?.httpProxy != null
            }.getOrDefault(false)
            if (viaManager) return true
            return runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { networkInterface ->
                    networkInterface.isUp && !networkInterface.isLoopback &&
                        listOf("tun", "tap", "ppp").any { networkInterface.name.startsWith(it) }
                }
            }.getOrDefault(false)
        }
    }
}
