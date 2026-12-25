package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Source changes invalidate both pending reads and offers retained by an install callback. */
internal class PluginMarketState(
    private val scope: CoroutineScope,
    private val load: suspend (String) -> PluginMarketResult,
) {
    private val offers = MutableStateFlow<List<PluginOffer>>(emptyList())
    private val refreshing = MutableStateFlow(false)
    private val failure = MutableStateFlow<String?>(null)
    private val selected = MutableStateFlow("")
    private val sources = MutableStateFlow<List<String>>(emptyList())
    val market = offers.asStateFlow()
    val marketLoading = refreshing.asStateFlow()
    val marketError = failure.asStateFlow()
    val marketSource = selected.asStateFlow()
    val marketSources = sources.asStateFlow()
    private var preferences: File? = null
    private var persistenceFailure: String? = null
    private var revision = 0L
    private var request: Job? = null

    @Synchronized
    fun initialize(file: File) {
        preferences = file
        if (!file.exists()) return
        try {
            val json = JSONObject(file.readText())
            val history = json.getJSONArray("sources")
            val restored = (0 until history.length()).map { PluginMarketCatalog.normalizeSource(history.getString(it)) }
                .filterNot(PluginMarketCatalog::isBuiltinSource).distinct()
            val source = PluginMarketCatalog.normalizeSource(json.getString("source"))
            sources.value = if (!PluginMarketCatalog.isBuiltinSource(source) && source !in restored) restored + source else restored
            selected.value = source
        } catch (error: Exception) {
            persistenceFailure = packageText(R.string.maple_plugin_packages_market_source_read, "Market source settings could not be read: %1\$s", error.message.orEmpty())
            failure.value = persistenceFailure
        }
    }

    @Synchronized
    fun selectMarketSource(url: String) {
        val source = PluginMarketCatalog.normalizeSource(url)
        val history = if (!PluginMarketCatalog.isBuiltinSource(source) && source !in sources.value) sources.value + source else sources.value
        if (source != selected.value) changeSource(source, history)
        else {
            save(source, history)
            refreshMarket()
        }
    }

    @Synchronized
    fun removeMarketSource(url: String) {
        val source = PluginMarketCatalog.normalizeSource(url)
        if (PluginMarketCatalog.isBuiltinSource(source) || source !in sources.value) return
        val history = sources.value - source
        if (selected.value == source) changeSource("", history)
        else {
            sources.value = history
            val previousPersistenceFailure = persistenceFailure
            save(selected.value, history)
            if (persistenceFailure != null || failure.value == previousPersistenceFailure) failure.value = persistenceFailure
        }
    }

    private fun changeSource(source: String, history: List<String>) {
        revision++
        request?.cancel()
        request = null
        offers.value = emptyList()
        selected.value = source
        sources.value = history
        save(source, history)
        refreshMarket()
    }

    @Synchronized
    fun refreshMarket() {
        if (request?.isActive == true) return
        val source = selected.value
        val generation = ++revision
        refreshing.value = true
        failure.value = persistenceFailure
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = load(source)
                synchronized(this@PluginMarketState) {
                    if (generation != revision) return@synchronized
                    offers.value = result.offers
                    failure.value = result.warning ?: persistenceFailure
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                synchronized(this@PluginMarketState) {
                    if (generation == revision) failure.value = error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName
                }
            } finally {
                synchronized(this@PluginMarketState) {
                    if (generation == revision) refreshing.value = false
                }
            }
        }
        request = job
        job.start()
    }

    @Synchronized
    fun <T> withCurrentOffer(offer: PluginOffer?, block: () -> T): T {
        if (offer != null && (offer.marketSource != selected.value || offer !in offers.value)) {
            packageFailure(R.string.maple_plugin_packages_market_source_changed, "The market source or package listing has changed. Select the package from the current market and retry.")
        }
        return block()
    }

    private fun save(source: String, history: List<String>) {
        val file = preferences ?: return
        try {
            Files.createDirectories(file.parentFile!!.toPath())
            val pending = File(file.parentFile, file.name + ".pending")
            pending.writeText(JSONObject().put("source", source).put("sources", JSONArray(history)).toString())
            try {
                Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            persistenceFailure = null
        } catch (error: IOException) {
            persistenceFailure = packageText(R.string.maple_plugin_packages_market_source_save, "Market source settings could not be saved: %1\$s", error.message.orEmpty())
        }
    }
}
