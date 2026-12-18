package io.github.mangi.eta.ui.screens.imagegen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleInferencePurpose
import io.github.mangi.eta.data.account.MapleInferenceVerification
import io.github.mangi.eta.data.account.MapleModelConnection
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenCredentials
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.Model
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Only connection changes invalidate a downloaded catalog; choosing a model does not. */
internal data class ImageGenCatalogConnection(
    private val backend: ImageGenBackend,
    private val config: Any,
    private val key: String,
) {
    override fun toString(): String = "ImageGenCatalogConnection(redacted)"

    companion object {
        fun of(settings: ImageGenSettings, credentials: ImageGenCredentials): ImageGenCatalogConnection = when (settings.backend) {
            ImageGenBackend.GEMINI -> ImageGenCatalogConnection(settings.backend, settings.gemini.copy(model = ""), credentials.geminiApiKey)
            ImageGenBackend.OPENAI_COMPATIBLE -> ImageGenCatalogConnection(settings.backend, settings.openAi.copy(model = "", quality = "auto"), credentials.openAiApiKey)
            ImageGenBackend.XAI -> ImageGenCatalogConnection(settings.backend, settings.xai.copy(model = ""), credentials.xaiApiKey)
            ImageGenBackend.DOUBAO -> ImageGenCatalogConnection(settings.backend, settings.doubao.copy(model = "", watermark = false), credentials.doubaoApiKey)
            ImageGenBackend.QWEN -> ImageGenCatalogConnection(settings.backend, settings.qwen.copy(model = "", promptExtend = true, watermark = false), credentials.qwenApiKey)
            ImageGenBackend.SILICONFLOW -> ImageGenCatalogConnection(settings.backend, settings.siliconFlow.copy(model = ""), credentials.siliconFlowApiKey)
        }
    }
}

/** The image connection has its own selection; it never changes the active chat group. */
internal class ImageGenMapleStore(
    private val scope: CoroutineScope,
    private val readModels: suspend (String) -> MapleResult<List<Model>> = MapleAccountRepository::groupImageModels,
    private val connect: suspend (String, String) -> MapleResult<MapleModelConnection> = MapleAccountRepository::connectImageGeneration,
    private val currentVerification: () -> MapleInferenceVerification? = {
        (MapleAccountRepository.state.value as? io.github.mangi.eta.data.account.MapleAccountState.SignedIn)?.inferenceVerification
    },
    private val cancelVerification: () -> Unit = MapleAccountRepository::cancelInferenceVerification,
    private val onConnected: () -> Unit,
) {
    var groups by mutableStateOf<List<MapleAccountGroup>>(emptyList())
        private set
    var group by mutableStateOf<String?>(null)
        private set
    var modelId by mutableStateOf<String?>(null)
        private set
    var models by mutableStateOf<List<Model>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    var awaitingVerification by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var identity: MapleSessionIdentity? = null
    private var loadJob: Job? = null
    private var connectJob: Job? = null
    private var revision = 0L
    private var lastConnection: MapleModelConnection? = null

    val canConnect: Boolean
        get() = !connecting && !loading && !awaitingVerification && group != null && models.any { it.modelId == modelId }

    fun prepare(
        nextIdentity: MapleSessionIdentity?,
        nextGroups: List<MapleAccountGroup>,
        savedGroup: String?,
        savedModel: String?,
    ) {
        if (identity != nextIdentity) {
            revision++
            loadJob?.cancel()
            connectJob?.cancel()
            loading = false
            connecting = false
            awaitingVerification = false
            identity = nextIdentity
            group = null
            modelId = null
            models = emptyList()
            loaded = false
            error = null
            lastConnection = null
        }
        groups = nextGroups
        if (group != null && groups.none { it.name == group }) {
            cancel()
            group = null
            modelId = null
            models = emptyList()
            loaded = false
        }
        if (group == null && savedGroup != null && groups.any { it.name == savedGroup }) {
            selectGroup(savedGroup, savedModel)
        }
    }

    fun selectGroup(name: String?, preferredModel: String? = null) {
        if (connecting || name == group && loaded) return
        cancelPendingVerification()
        revision++
        loadJob?.cancel()
        group = name?.takeIf { selected -> groups.any { it.name == selected } }
        modelId = preferredModel
        models = emptyList()
        loaded = false
        error = null
        loading = false
        if (group != null) loadModels()
    }

    fun selectModel(value: String) {
        if (connecting || models.none { it.modelId == value }) return
        cancelPendingVerification()
        modelId = value
        error = null
    }

    fun loadModels() {
        val selected = group ?: return
        if (connecting) return
        loadJob?.cancel()
        val request = ++revision
        val expectedIdentity = identity
        loading = true
        error = null
        loadJob = scope.launch {
            try {
                val result = readModels(selected)
                if (request != revision || identity != expectedIdentity || group != selected) return@launch
                when (result) {
                    is MapleResult.Success -> {
                        models = result.value
                        loaded = true
                        modelId = modelId?.takeIf { selectedModel -> models.any { it.modelId == selectedModel } }
                            ?: models.firstOrNull()?.modelId
                    }
                    is MapleResult.Failure -> error = result.message
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (request == revision) loading = false
            }
        }
    }

    fun connectSelected() {
        if (!canConnect) return
        val selectedGroup = group ?: return
        val selectedModel = modelId ?: return
        val request = revision
        val expectedIdentity = identity
        connecting = true
        error = null
        connectJob = scope.launch {
            try {
                val result = connect(selectedGroup, selectedModel)
                if (request != revision || identity != expectedIdentity) return@launch
                when (result) {
                    is MapleResult.Success -> acceptConnection(result.value)
                    is MapleResult.Failure -> {
                        awaitingVerification = currentVerification()?.purpose == MapleInferencePurpose.IMAGE
                        if (!awaitingVerification) error = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (request == revision) connecting = false
            }
        }
    }

    fun acceptConnection(connection: MapleModelConnection?) {
        if (connection == null || connection == lastConnection) return
        lastConnection = connection
        if (connection.group != group || !connecting && !awaitingVerification) return
        awaitingVerification = false
        error = null
        onConnected()
    }

    fun verificationChanged(verification: MapleInferenceVerification?) {
        if (verification?.purpose == MapleInferencePurpose.IMAGE) return
        awaitingVerification = false
    }

    fun cancel() {
        revision++
        loadJob?.cancel()
        cancelPendingVerification()
        connectJob?.cancel()
        loading = false
        connecting = false
    }

    private fun cancelPendingVerification() {
        if ((connecting || awaitingVerification) && currentVerification()?.purpose != MapleInferencePurpose.CHAT) cancelVerification()
        awaitingVerification = false
    }
}
