package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.ui.screens.settings.showSettingsWriteFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val phoneSettingsWrites = Mutex()

/** 保留 Store 的提交顺序和生效规则，UI 只负责提交动作。 */
internal class PhoneSettingsWriter(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext

    fun submit(write: () -> Unit, afterWrite: () -> Unit = {}) {
        scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
            try {
                phoneSettingsWrites.withLock {
                    withContext(Dispatchers.IO) { write() }
                    afterWrite()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showSettingsWriteFailed(appContext)
            }
        }
    }
}

@Composable
internal fun rememberPhoneSettingsWriter(context: Context): PhoneSettingsWriter {
    val scope = rememberPhoneOperationScope(context)
    val appContext = context.applicationContext
    return remember(appContext, scope) { PhoneSettingsWriter(appContext, scope) }
}

/** Network pairing and screen startup share the app scope, not the preference-write mutex. */
@Composable
internal fun rememberPhoneOperationScope(context: Context): CoroutineScope {
    val pageScope = rememberCoroutineScope()
    val appContext = context.applicationContext
    return (appContext as? EtaApp)?.container?.applicationScope ?: pageScope
}
