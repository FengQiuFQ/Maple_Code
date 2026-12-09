package io.github.mangi.eta.ui.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.mangi.eta.agent.approval.ApprovalSettingsStore
import io.github.mangi.eta.ui.state.AgentAppState
import io.github.mangi.eta.ui.state.AgentConversationStore
import io.github.mangi.eta.ui.state.AgentMemoryStore
import io.github.mangi.eta.ui.state.AgentSkillsStore
import io.github.mangi.eta.ui.state.PermissionHealthStore
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Activity 级状态所有者；配置变更只重建 UI，不替换正在运行的 Agent 会话。 */
internal class AgentAppViewModel(application: Application) : AndroidViewModel(application) {
    var state by mutableStateOf<AgentAppState?>(null)
        private set
    private val initialization = viewModelScope.async {
        // 完整加载选中会话与持久化基线后才创建状态，恢复任务不会看到空快照。
        val conversations = withContext(Dispatchers.IO) {
            ApprovalSettingsStore.init(application)
            AgentConversationStore.loadAsync(application)
        }
        AgentAppState(
            context = application,
            scope = viewModelScope,
            initialConversations = conversations,
        ).also { state = it }
    }

    suspend fun awaitInitialized() {
        initialization.await()
    }
    val skills = AgentSkillsStore(application, viewModelScope)
    val memory = AgentMemoryStore(application, viewModelScope)
    val permissionHealth = PermissionHealthStore(application, viewModelScope)
    private val terminalHost by lazy(LazyThreadSafetyMode.NONE) { TerminalSessionHost.get(application) }
    val terminalStore get() = terminalHost.terminal
    val consoleStore get() = terminalHost.console
}
