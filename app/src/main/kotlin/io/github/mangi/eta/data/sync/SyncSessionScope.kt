package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.account.MapleSessionIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 同步密钥与在途任务都绑定一次登录，同一账户重新登录也需要重新解锁。 */
internal class SyncSessionScope(
    private val identities: StateFlow<MapleSessionIdentity?>,
    scope: CoroutineScope,
    onIdentityChanged: (MapleSessionIdentity?) -> Unit,
) {
    private data class OwnedKey(val identity: MapleSessionIdentity, val key: SyncCrypto.SyncKey)
    private data class Operation(val identity: MapleSessionIdentity, val job: Job)

    @Volatile private var unlocked: OwnedKey? = null
    @Volatile private var operation: Operation? = null

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            identities.drop(1).collect { identity ->
                synchronized(this@SyncSessionScope) {
                    if (unlocked?.identity != identity) unlocked = null
                }
                operation?.takeIf { it.identity != identity }?.job?.cancel(SyncSessionChangedException())
                onIdentityChanged(identity)
            }
        }
    }

    val identity: MapleSessionIdentity? get() = identities.value

    fun keyFor(identity: MapleSessionIdentity): SyncCrypto.SyncKey? =
        unlocked?.takeIf { it.identity == identity && identities.value == identity }?.key

    fun setKey(identity: MapleSessionIdentity, key: SyncCrypto.SyncKey) {
        synchronized(this) {
            check(identity)
            unlocked = OwnedKey(identity, key)
            check(identity)
        }
    }

    fun clearKey() { synchronized(this) { unlocked = null } }

    fun lock() {
        clearKey()
        operation?.job?.cancel(SyncSessionChangedException())
    }

    fun check(identity: MapleSessionIdentity) {
        if (identities.value != identity) throw SyncSessionChangedException()
    }

    /** 调用方持有仓库的 Mutex；子作用域让账户切换只取消当前操作。 */
    suspend fun <T> run(identity: MapleSessionIdentity, block: suspend () -> T): T = coroutineScope {
        val current = Operation(identity, requireNotNull(currentCoroutineContext()[Job]))
        operation = current
        try {
            currentCoroutineContext().ensureActive()
            check(identity)
            block().also { check(identity) }
        } finally {
            if (operation === current) operation = null
        }
    }
}
