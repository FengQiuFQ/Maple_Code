package io.github.mangi.eta.agent.plugin

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.data.theme.pluginThemeOwner
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The package stays outside the rootfs until both its validation and the atomic Linux activation complete. */
internal suspend fun <T> preparePluginPackage(
    prepare: suspend () -> Unit,
    unpack: suspend (preparing: () -> Boolean) -> T,
): T = coroutineScope {
    val environment = async(start = CoroutineStart.UNDISPATCHED) { prepare() }
    val manifest = unpack { !environment.isCompleted }
    environment.await()
    currentCoroutineContext().ensureActive()
    manifest
}

internal object PluginStore {
    const val IMPORT_JOB = ":import"
    private const val INDEX_JOB = ":registry"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Unit>()
    private val reading = MutableStateFlow(false)
    val loading = reading.asStateFlow()
    private lateinit var context: Context
    private lateinit var registry: PluginRegistry
    private val changes = Mutex()
    private val records = linkedMapOf<String, PluginRecord>()
    private val serial = AtomicLong()
    @Volatile private var localeTag = ""
    private class Instance(val generation: Long, val process: PluginProcess, val project: PluginProjectBridge?) {
        val transcriptMutex = Mutex()
        val events = Channel<JSONObject>(64)
        private val usageReaders = linkedSetOf<String>()
        private val completedRoutes = linkedMapOf<String, PluginModelRoute>()

        @Synchronized fun recordResponse(sessionId: String, route: PluginModelRoute) {
            completedRoutes.remove(sessionId)
            completedRoutes[sessionId] = route
            if (completedRoutes.size > 64) completedRoutes.remove(completedRoutes.keys.first())
        }

        @Synchronized fun lastRoute(sessionId: String) = completedRoutes[sessionId]

        @Synchronized fun observeUsage(sessionId: String) {
            usageReaders.remove(sessionId)
            usageReaders.add(sessionId)
            if (usageReaders.size > 64) usageReaders.remove(usageReaders.first())
        }

        @Synchronized fun observesUsage(sessionId: String) = sessionId in usageReaders

        fun stop(allowFlush: Boolean) {
            events.cancel()
            process.stop(allowFlush)
        }
    }
    private val running = ConcurrentHashMap<String, Instance>()
    private val tasks = ConcurrentHashMap<String, Job>()
    private val pendingSwitches = mutableMapOf<String, Boolean>()
    private val retries = ConcurrentHashMap<String, () -> Unit>()

    private val entries = MutableStateFlow<List<PluginEntry>>(emptyList())
    private val operations = MutableStateFlow<Map<String, PluginJob>>(emptyMap())
    private val marketState = PluginMarketState(scope, PluginPackages::market)
    private val edits = MutableSharedFlow<PluginComposerInsertion>(extraBufferCapacity = 16)
    val installed = entries.asStateFlow()
    val jobs = operations.asStateFlow()
    val market = marketState.market
    val marketLoading = marketState.marketLoading
    val marketError = marketState.marketError
    val marketSource = marketState.marketSource
    val marketSources = marketState.marketSources
    val insertions = edits.asSharedFlow()

    @Synchronized
    fun initialize(context: Context) {
        if (::context.isInitialized) return
        this.context = context.applicationContext
        localeTag = this.context.resources.configuration.locales[0].toLanguageTag()
        registry = PluginRegistry(File(this.context.noBackupFilesDir, "plugins.json"))
        PluginPackages.initialize(this.context)
        marketState.initialize(File(this.context.noBackupFilesDir, "plugin-market-sources.json"))
        restore()
        scope.launch {
            WorkspaceSelectionStore.state.collect { selection ->
                val host = running["dsh-ddj-go"] ?: return@collect
                val project = host.project ?: return@collect
                if (selection.unavailable != null || installed.value.none {
                        it.name == "dsh-ddj-go" && it.supportsProject && it.projectPath == selection.current.path
                    }) {
                    runCatching { project.clear() }.onFailure { log("dsh-ddj-go", reason(it)) }
                }
            }
        }
    }

    private fun restore() {
        if (!reading.compareAndSet(false, true)) return
        scope.launch {
            try {
                val saved = registry.load().map { record ->
                    val icon = pluginPackageIcon(directory(record.directory))
                    record.copy(entry = record.entry.copy(packageIcon = icon, installedFrom = record.marketSource.takeUnless { record.local }))
                }
                records.putAll(saved.associateBy { it.entry.name })
                publish()
                operations.update { it - INDEX_JOB }
                retries.remove(INDEX_JOB)
                saved.filter { it.active }.forEach { restart(it.entry.name) }
            } catch (failure: Exception) {
                val error = reason(failure)
                retries[INDEX_JOB] = ::restore
                operations.update { it + (INDEX_JOB to PluginJob(INDEX_JOB, error, listOf(error), error, false)) }
            } finally {
                ready.complete(Unit)
                reading.value = false
            }
        }
    }

    fun refreshMarket() = marketState.refreshMarket()

    fun selectMarketSource(url: String) = marketState.selectMarketSource(url)

    fun removeMarketSource(url: String) = marketState.removeMarketSource(url)

    fun updateLocale(tag: String) {
        if (tag == localeTag) return
        localeTag = tag
        scope.launch {
            ready.await()
            for (entry in installed.value.filter { it.enabled }) {
                try {
                    val result = request(entry, "describe", JSONObject().put("locale", tag))
                    changes.withLock {
                        val old = records[entry.name] ?: return@withLock
                        if (localeTag != tag || old.entry.generation != entry.generation) return@withLock
                        val native = result.optJSONObject("native") ?: return@withLock
                        records[entry.name] = old.copy(entry = old.entry.copy(
                            native = native, title = native.optString("title").ifBlank { entry.title },
                            registeredHooks = result.optJSONArray("registeredHooks").strings().toSet(),
                            registeredBeforeSend = result.optBoolean("registeredBeforeSend"),
                            registeredSessionEvents = result.optBoolean("registeredSessionEvents"),
                            registeredLlmStream = result.optBoolean("registeredLlmStream"),
                            registeredPrompts = result.optInt("registeredPrompts"),
                            registeredSkills = result.optInt("registeredSkills"),
                            registeredToolGuards = result.optInt("registeredToolGuards").coerceAtLeast(0),
                        ))
                        publish()
                    }
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    log(entry.name, reason(failure))
                }
            }
        }
    }

    fun install(offer: PluginOffer) = installPackage(offer, null)

    fun importArchive(uri: Uri) = installPackage(null, uri)

    private fun installPackage(offer: PluginOffer?, uri: Uri?) {
        val key = offer?.name ?: IMPORT_JOB
        task(key) {
            marketState.withCurrentOffer(offer) {}
            if (offer != null) changes.withLock { records[key]?.requireMarketSource(offer) }
            val id = UUID.randomUUID().toString()
            val dir = directory(id)
            val staging = File(context.filesDir, ".plugin-stage-$id")
            var committed = false
            var moved = false
            try {
                val manifest = preparePluginPackage(
                    prepare = { prepareEnvironment(key) },
                    unpack = { preparing ->
                        PluginPackages.stage(context, offer, uri, staging) { message, progress ->
                            if (!preparing()) stage(key, message, progress)
                            else if (progress == null || progress == 1f) log(key, message)
                        }
                    },
                )
                currentCoroutineContext().ensureActive()
                marketState.withCurrentOffer(offer) {}
                Files.createDirectories(dir.parentFile!!.toPath())
                Files.move(staging.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE)
                moved = true
                val name = manifest.getString("name")
                val old = changes.withLock { records[name] }
                // Local archives cannot claim an installed package's private configuration.
                check(old == null || (offer != null && !old.local)) {
                    context.getString(R.string.maple_plugin_store_duplicate, name)
                }
                old?.requireMarketSource(offer)
                if (old != null) {
                    val previous = directory(old.directory)
                    copyPluginData(File(previous, ".maple-data"), File(dir, ".maple-data"))
                    copyPluginData(PluginProcessLaunch.workspaces(previous), PluginProcessLaunch.workspaces(dir))
                }
                val entry = PluginEntry(
                    name, manifest.getString("version"), offer?.title ?: name,
                    offer?.description ?: manifest.optString("description"),
                    web = manifest.optJSONObject("dsh")?.has("client") == true,
                    disabledSurfaces = old?.entry?.disabledSurfaces.orEmpty(),
                    packageIcon = pluginPackageIcon(dir, manifest),
                    installedFrom = offer?.marketSource,
                )
                val record = PluginRecord(entry, id, old?.active ?: true, uri != null, old?.settings ?: JSONObject(),
                    marketSource = offer?.marketSource.orEmpty())
                if (record.active) activate(key, record, manifest, previous = old, offer = offer)
                else changes.withLock {
                    currentCoroutineContext().ensureActive()
                    marketState.withCurrentOffer(offer) {
                        commit(record.copy(entry = entry.copy(issues = PluginPackages.compatibilityIssues(manifest))), null)
                    }
                }
                committed = true
                if (old != null) clean(key, directory(old.directory))
            } finally {
                if (!committed) clean(key, if (moved) dir else staging)
            }
        }
    }

    @Synchronized
    fun setEnabled(name: String, enabled: Boolean) {
        val pending = tasks[name]
        if (pending != null) {
            pendingSwitches[name] = enabled
            if (!enabled) pending.cancel()
            return
        }
        if (enabled) restart(name) else task(name) {
            changes.withLock {
                val record = record(name)
                stage(name, R.string.maple_plugin_store_stopping)
                commit(record.copy(active = false, entry = record.entry.stopped()), null)
            }
        }
    }

    fun setProjectAccess(entry: PluginEntry, path: String, enabled: Boolean) {
        val name = entry.name
        task(name, inlineSave = true) {
            val project = changes.withLock {
                val old = record(name)
                val selection = WorkspaceSelectionStore.state.value
                check(old.entry.supportsProject && old.entry.generation == entry.generation &&
                    selection.current.path == path && (!enabled || selection.unavailable == null && File(path).isAbsolute)) {
                    context.getString(R.string.maple_plugin_project_unavailable)
                }
                val saved = old.copy(entry = old.entry.copy(
                    projectPath = path.takeIf { enabled }, transcriptImportEnabled = false,
                ))
                registry.save((records + (name to saved)).values)
                records[name] = saved
                publish()
                running[name]?.project
            }
            project?.clear()
        }
    }

    fun setSurfaceEnabled(entry: PluginEntry, surface: String, enabled: Boolean) {
        val name = entry.name
        task(name, inlineSave = true) {
            changes.withLock {
                val old = record(name)
                if (enabled && surface == "transcriptImport") {
                    val selection = WorkspaceSelectionStore.state.value
                    check(selection.unavailable == null && selection.current.path == old.entry.projectPath &&
                        old.entry.projectPath == entry.projectPath) {
                        context.getString(R.string.maple_plugin_project_unavailable)
                    }
                }
                val saved = old.withSurfaceEnabled(entry, surface, enabled)
                    ?: throw IOException(context.getString(R.string.maple_plugin_settings_surface_missing))
                stage(name, R.string.maple_plugin_settings_surface_saving)
                registry.save((records + (name to saved)).values)
                records[name] = saved
                publish()
            }
        }
    }

    fun restart(name: String) {
        task(name) {
            val saved = changes.withLock { record(name) }
            activate(name, saved.copy(active = true))
        }
    }

    fun saveConfig(name: String, config: JSONObject) {
        task(name) {
            val old = changes.withLock { record(name) }
            val settings = pluginConfigWithSecrets(config, old.settings, old.entry.schema)
            stage(name, R.string.maple_plugin_store_saving)
            val updated = old.copy(settings = settings)
            if (old.active || old.entry.needsConfig) activate(name, updated.copy(active = true))
            else changes.withLock {
                commit(updated.copy(entry = old.entry.copy(config = publicPluginConfig(settings, old.entry.schema))), null)
            }
        }
    }

    fun remove(name: String) {
        task(name) {
            changes.withLock {
                val old = record(name)
                stage(name, R.string.maple_plugin_store_removing)
                commit(old.copy(active = false, entry = old.entry.stopped()), null)
                AppearanceSettingsRepository.update {
                    if (pluginThemeOwner(it.pluginThemeId) == name) it.copy(pluginThemeId = null) else it
                }
                registry.save(records.filterKeys { it != name }.values)
                records.remove(name)
                publish()
                clean(name, directory(old.directory))
            }
        }
    }

    private suspend fun prepareEnvironment(key: String) {
        PluginProcess.prepare(context, log = { log(key, it) }) { message, progress ->
            stage(key, message, progress)
        }
    }

    private suspend fun activate(key: String, saved: PluginRecord, packageJson: JSONObject? = null, previous: PluginRecord? = saved, offer: PluginOffer? = null) {
        if (packageJson == null) prepareEnvironment(key)
        val dir = directory(saved.directory)
        val name = saved.entry.name
        val manifest = packageJson ?: JSONObject(File(dir, "package.json").readText())
        check(manifest.optString("name") == name && manifest.optString("version") == saved.entry.version &&
            (!(saved.entry.supportsSessionDirectory || saved.entry.supportsTranscriptPreview) ||
                matchesSessionPackage(dir, manifest)) &&
            (!saved.entry.supportsPluginCatalog || matchesCatalogPackage(dir, manifest))) {
            context.getString(R.string.maple_plugin_process_package_invalid)
        }
        stage(key, R.string.maple_plugin_store_starting)
        val generation = serial.incrementAndGet()
        val process = PluginProcess(context, dir, { line ->
            log(if (running[name]?.generation == generation) name else key, line)
        }, { error -> onExit(name, generation, error) })
        var keep = false
        try {
            val result = process.start(saved.settings, saved.entry.supportsHistoryImport) { message, progress -> stage(key, message, progress) }
            val native = result.optJSONObject("native") ?: JSONObject()
            val issues = PluginPackages.compatibilityIssues(manifest) + result.optJSONArray("issues").strings()
            val entry = saved.entry.copy(
                title = native.optString("title").ifBlank { saved.entry.title },
                icon = native.optString("icon"),
                enabled = true, generation = generation, error = null, native = native, needsConfig = false,
                tools = result.optJSONArray("tools").objects(),
                commands = result.optJSONArray("commands").objects(),
                modelRoutes = result.optJSONArray("modelRoutes").objects(),
                features = result.optJSONArray("features").strings().toSet(),
                registeredHooks = result.optJSONArray("registeredHooks").strings().toSet(),
                registeredBeforeSend = result.optBoolean("registeredBeforeSend"),
                registeredSessionEvents = result.optBoolean("registeredSessionEvents"),
                registeredLlmStream = result.optBoolean("registeredLlmStream"),
                registeredPrompts = result.optInt("registeredPrompts"),
                registeredSkills = result.optInt("registeredSkills"),
                registeredToolGuards = result.optInt("registeredToolGuards").coerceAtLeast(0),
                config = result.optJSONObject("config") ?: JSONObject(),
                schema = result.optJSONObject("schema") ?: JSONObject(),
                issues = issues.distinct(),
            )
            // Host preparation and npm can take minutes. Serialize only publication, not unrelated switches.
            changes.withLock {
                currentCoroutineContext().ensureActive()
                check(process.connected) { context.getString(R.string.maple_plugin_process_exited) }
                check(records[name]?.directory == previous?.directory) {
                    context.getString(R.string.maple_plugin_store_duplicate, name)
                }
                if (!entry.hasRegistrations()) {
                    val error = (listOf(context.getString(R.string.maple_plugin_store_no_entry)) + entry.issues).joinToString("\n")
                    if (previous != null || (entry.schema.optJSONObject("properties")?.length() ?: 0) == 0) throw IOException(error)
                    marketState.withCurrentOffer(offer) {
                        commit(saved.copy(active = false, entry = entry.stopped().copy(needsConfig = true)), null)
                    }
                    log(key, error)
                    stage(key, R.string.maple_plugin_store_needs_config)
                    operations.update { jobs -> jobs + (key to jobs.getValue(key).copy(running = false)) }
                    return
                }
                marketState.withCurrentOffer(offer) {
                    val project = if (entry.supportsProject && !entry.supportsTranscriptPreview) {
                        PluginProjectBridge(process.projectRoot, File(dir, "assets"))
                    } else null
                    commit(saved.copy(entry = entry), Instance(generation, process, project))
                }
                keep = true
            }
        } finally {
            if (!keep) process.close()
        }
    }

    private fun PluginEntry.stopped(reason: String? = null) =
        copy(enabled = false, generation = 0, native = JSONObject(), tools = emptyList(), commands = emptyList(), error = reason,
            modelRoutes = emptyList(), registeredBeforeSend = false, registeredHooks = emptySet(), registeredSessionEvents = false,
            registeredLlmStream = false, registeredPrompts = 0, registeredSkills = 0, registeredToolGuards = 0, features = emptySet())

    /** The old host stays live until init and the atomic index write both succeeded. */
    private fun commit(saved: PluginRecord, instance: Instance?) {
        val name = saved.entry.name
        registry.save((records + (name to saved)).values)
        val old = if (instance == null) running.remove(name) else running.put(name, instance)
        records[name] = saved
        publish()
        old?.stop(allowFlush = instance == null)
        if (old?.project != null && instance == null) scope.launch {
            runCatching { old.project.clear() }.onFailure { log(name, reason(it)) }
        }
        if (instance != null) {
            if (PluginModelCatalog.supports(saved.entry)) scope.launch { observeModels(name, instance) }
            scope.launch {
                for (event in instance.events) {
                    try {
                        request(saved.entry, "event", event)
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        log(name, reason(failure))
                    }
                }
            }
        }
    }

    private suspend fun observeModels(name: String, instance: Instance) {
        for (change in instance.process.modelChanges) {
            if (running[name] !== instance) return
            val routes = try {
                instance.process.request("models.list", JSONObject()).getJSONArray("modelRoutes").objects()
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (running[name] === instance) log(name, reason(failure))
                continue
            }
            changes.withLock {
                if (running[name] !== instance) return
                val current = record(name)
                if (current.entry.modelRoutes.map { it.toString() } != routes.map { it.toString() }) {
                    records[name] = current.copy(entry = current.entry.copy(modelRoutes = routes))
                    publish()
                }
            }
        }
    }

    private fun onExit(name: String, generation: Long, message: String) {
        scope.launch {
            changes.withLock {
                val host = running[name] ?: return@withLock
                if (generation != host.generation) return@withLock
                running.remove(name)
                host.events.cancel()
                runCatching { host.project?.clear() }.onFailure { log(name, reason(it)) }
                val error = message.ifBlank { context.getString(R.string.maple_plugin_process_exited) }
                val old = record(name)
                records[name] = old.copy(entry = old.entry.stopped(error))
                publish()
                retries[name] = { restart(name) }
                operations.update { jobs ->
                    val job = jobs[name] ?: PluginJob(name, error)
                    jobs + (name to job.copy(stage = error, running = false, error = error, log = (job.log + error).takeLast(160)))
                }
            }
        }
    }

    fun recordModelResponse(entry: PluginEntry, sessionId: String, route: PluginModelRoute) {
        running[entry.name]?.takeIf { it.generation == entry.generation }?.recordResponse(sessionId, route)
    }

    // No project, prompt metadata, account credentials or HTTP configuration on this route.
    suspend fun completePluginModel(
        config: AgentModelClient.ModelConfig,
        params: JSONObject,
        onDelta: (JSONObject) -> Unit,
    ): JSONObject {
        require(config.authMode == PluginModelCatalog.AUTH_MODE && config.baseUrl.isEmpty() && config.apiKey.isEmpty())
        fun stale(): Nothing = throw IOException(context.getString(R.string.maple_plugin_store_stale))
        val (entry, provider) = PluginModelCatalog.route(installed.value, config.providerId, config.model) ?: stale()
        val host = running[entry.name]?.takeIf { it.generation == entry.generation } ?: stale()
        var snapshot = entry
        fun ensureCurrent() {
            if (running[entry.name] !== host) stale()
            val entries = installed.value
            if (entries.none { it === snapshot }) {
                snapshot = PluginModelCatalog.route(entries, config.providerId, config.model)?.first
                    ?.takeIf { it.generation == host.generation } ?: stale()
            }
        }
        val payload = JSONObject().put("provider", provider).put("model", config.model)
            .put("messages", params.getJSONArray("messages"))
        for (key in listOf("tools", "maxTokens", "reasoningEffort")) {
            if (params.has(key)) payload.put(key, params.get(key))
        }
        ensureCurrent()
        return host.process.request("model.complete", payload, onDelta = {
            ensureCurrent()
            onDelta(it)
        }).also { ensureCurrent() }
    }

    suspend fun request(entry: PluginEntry, op: String, params: JSONObject = JSONObject()): JSONObject {
        require(op != "model.complete" && op != "model.ack" && op != "models.list")
        require(op != "history.read" || entry.supportsHistoryImport)
        fun instance(): Instance = running[entry.name]?.takeIf { host ->
            entry.enabled && host.generation == entry.generation && (op != "tools.guard" ||
                installed.value.singleOrNull { it.name == entry.name }?.matchesFileGuard(entry) == true)
        }
            ?: throw IOException(context.getString(R.string.maple_plugin_store_stale))
        // Phone approval sends identifiers and operation flags only, never host context.
        val sessionId = if (op == "screen.confirm" || op == "screen.result") null else pluginRequestSessionId(params, op)
        val hostContext = if (sessionId != null || op in setOf("feed", "view", "invoke", "micro", "fence", "beforeSend")) {
            withContext(Dispatchers.Main.immediate) { PluginHooks.hostContext(sessionId.orEmpty()) }
        } else null
        val host = instance()
        val request = pluginRequestWithHostContext(params, hostContext, op)
        if (sessionId != null && op != "tools.guard" && installed.value.any {
                it.name == entry.name && it.generation == host.generation && it.enabled &&
                    it.registeredPrompts > 0 && it.isSurfaceEnabled("systemPrompt")
            }) {
            val route = host.lastRoute(sessionId)
            if (op == "prompts" || route != null) {
                val metadata = request.optJSONObject("hostContext") ?: JSONObject().put("sessionId", sessionId)
                request.put("hostContext", metadata.put("lastModelRequest", route?.toJson() ?: JSONObject.NULL))
            }
        }
        request.remove("projectLabel")
        request.remove("projectRevision")
        request.remove("modelText")
        request.remove("transcriptPreview")
        request.remove("transcriptImport")
        request.remove("sessionDirectory")
        request.remove("pluginCatalog")
        if (entry.supportsPluginCatalog && when (op) {
                "command" -> request.opt("name") == "alias"
                "view", "feed", "invoke" -> request.opt("id") == "aliases"
                else -> false
            }
        ) return runPluginCatalog(entry, request, installed) {
            instance().process.request(op, request).also { instance() }
        }
        if (entry.supportsSessionDirectory && op == "tool") {
            return runPluginSessionDirectory(entry, request, installed, { limit ->
                instance()
                EtaDatabase.get(context).conversationDao().storedConversationIds(limit)
            }) { instance().process.request(op, request).also { instance() } }
        }
        if (entry.supportsTranscriptPreview && op == "tool") return withContext(Dispatchers.IO) {
            host.transcriptMutex.withLock {
                instance()
                runPluginTranscriptPreview(entry, request, installed, WorkspaceSelectionStore.state, host.process.projectRoot) {
                    instance().process.request(op, request).also { instance() }
                }
            }
        }
        val modelAction = if (entry.supportsDraftRewrite) {
            request.opt("id") == "rewrite-draft" && !request.optJSONObject("context")?.optString("draft").isNullOrBlank()
        } else request.opt("action") == "organize"
        if (entry.supportsModelText && op == "invoke" && modelAction) {
            return runPluginModelAction(entry, request, installed, { id ->
                instance()
                withContext(Dispatchers.Main.immediate) { PluginHooks.hostContext(id) }
            }) { modelCall -> instance().process.request(op, request, modelCall = modelCall) }
        }
        val project = host.project.takeUnless { op == "tools.guard" }
        val result = if (project == null) host.process.request(op, request) else withContext(Dispatchers.IO) {
            project.mutex.withLock {
                instance()
                val selection = WorkspaceSelectionStore.state.value
                val folder = selection.current
                val granted = installed.value.firstOrNull { it.name == entry.name }?.projectPath == folder.path
                if (granted && selection.unavailable != null) throw IOException(context.getString(R.string.maple_plugin_project_unavailable))
                val displayName = if (selection.isDefault) context.getString(R.string.maple_home_workspace_default) else folder.displayName
                val label = project.prepare(if (granted) File(folder.path) else null, displayName, op, SystemClock.elapsedRealtime())
                currentCoroutineContext().ensureActive()
                fun ensureSelection() {
                    val current = WorkspaceSelectionStore.state.value
                    if (selection.current != current.current || selection.unavailable != current.unavailable ||
                        granted != (installed.value.firstOrNull { it.name == entry.name }?.projectPath == folder.path)
                    ) throw IOException(context.getString(R.string.maple_plugin_store_stale))
                }
                ensureSelection()
                instance().process.request(op, request.put("projectLabel", label).put("projectRevision", project.revision))
                    .also { ensureSelection() }
            }
        }
        instance()
        // Lazy session readers only receive future usage for this session and instance.
        if (sessionId != null && op in setOf("view", "feed", "tool", "command") && result.optBoolean("observesUsage")) {
            host.observeUsage(sessionId)
        }
        return result
    }

    fun event(name: String, data: JSONObject) {
        for (entry in installed.value) {
            val host = running[entry.name]?.takeIf { it.generation == entry.generation } ?: continue
            val observesUsage = name == "llm.usage" && host.observesUsage(data.optString("sessionId"))
            if (!PluginHooks.acceptsEvent(entry, name, observesUsage)) continue
            host.events.trySend(JSONObject().put("name", name).put("data", data))
        }
    }

    fun insert(sessionId: String, text: String, requireEmptyDraft: Boolean = false) {
        scope.launch { edits.emit(PluginComposerInsertion(sessionId, text, requireEmptyDraft)) }
    }

    fun cancel(name: String) { tasks[name]?.cancel() }

    fun retry(name: String) {
        val retry = retries[name]
        if (retry != null) retry() else if (installed.value.any { it.name == name }) restart(name)
    }

    @Synchronized
    private fun task(key: String, inlineSave: Boolean = false, work: suspend () -> Unit) {
        // Failure is consumed by invokeOnCompletion and shown in the owning job, not thrown on the UI thread.
        val job = scope.async(start = CoroutineStart.LAZY) {
            ready.await()
            jobs.value[INDEX_JOB]?.error?.let { throw IOException(it) }
            work()
        }
        if (tasks.putIfAbsent(key, job) != null) {
            job.cancel()
            return
        }
        val queued = context.getString(R.string.maple_plugin_store_queued)
        operations.update { it + (key to PluginJob(key, queued, listOf(queued), inlineSave = inlineSave)) }
        retries[key] = { task(key, inlineSave, work) }
        job.invokeOnCompletion { cause ->
            val error = cause?.let(::reason)
            val stage = error ?: context.getString(R.string.maple_plugin_store_done)
            operations.update { jobs ->
                val current = jobs[key] ?: return@update jobs
                if (!current.running) return@update jobs
                jobs + (key to current.copy(stage = stage, log = (current.log + stage).takeLast(160),
                    running = false, error = error, progress = if (error == null) 1f else null))
            }
            if (error == null) retries.remove(key)
            synchronized(this@PluginStore) {
                tasks.remove(key, job)
                val requested = pendingSwitches.remove(key)
                val entry = installed.value.firstOrNull { it.name == key }
                if (requested != null && entry != null && (!requested || !entry.enabled)) {
                    setEnabled(key, requested)
                }
            }
        }
        job.start()
    }

    private fun stage(key: String, res: Int) = stage(key, context.getString(res), null)

    private fun stage(key: String, message: String, progress: Float?) {
        operations.update { jobs ->
            val job = jobs[key] ?: return@update jobs
            if (job.stage == message && job.progress == progress) return@update jobs
            val record = job.stage != message && (progress == null || progress == 0f || progress == 1f)
            jobs + (key to job.copy(stage = message, progress = progress,
                log = if (record) (job.log + message).takeLast(160) else job.log))
        }
    }

    fun logContributionFailure(entry: PluginEntry, op: String) {
        if (running[entry.name]?.generation == entry.generation) {
            log(entry.name, context.getString(R.string.maple_plugin_contribution_failed, op))
        }
    }

    private fun log(key: String, line: String) {
        operations.update { jobs ->
            val job = jobs[key] ?: PluginJob(key, context.getString(R.string.maple_plugin_store_started), running = false)
            jobs + (key to job.copy(log = (job.log + line.lines().takeLast(160).map { it.take(2000) }).takeLast(160)))
        }
    }

    private fun record(name: String) = records[name] ?: throw IOException(context.getString(R.string.maple_plugin_store_stale))

    private fun publish() { entries.value = records.values.map { it.entry } }

    private fun directory(id: String): File = File(PluginProcess.pluginRoot(context), "packages/$id")

    private fun clean(key: String, dir: File) {
        if (dir.parentFile == File(PluginProcess.pluginRoot(context), "packages")) {
            runCatching { deletePluginDirectory(PluginProcessLaunch.workspaces(dir)) }.onFailure { log(key, reason(it)) }
        }
        runCatching { deletePluginDirectory(dir) }.onFailure { log(key, reason(it)) }
    }

    private fun reason(failure: Throwable): String = when (failure) {
        is CancellationException -> context.getString(R.string.maple_plugin_store_cancelled)
        else -> failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName
    }
}
