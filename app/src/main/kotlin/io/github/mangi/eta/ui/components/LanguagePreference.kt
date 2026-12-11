package io.github.mangi.eta.ui.components

import android.content.Context
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.LanguageSettingsRepository
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference

private data class LanguagePreferenceSnapshot(
    val context: Context,
    val repository: LanguageSettingsRepository,
    val locales: List<Locale>,
    val labels: List<String>,
    val selectedLocale: Locale?,
)

private var cachedLanguagePreference: LanguagePreferenceSnapshot? = null

@Composable
internal fun LanguagePreference(
    startAction: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val configuration = LocalConfiguration.current
    var snapshot by remember(context) {
        mutableStateOf(cachedLanguagePreference?.takeIf { it.context === context })
    }
    var selectionRevision by remember(context) { mutableLongStateOf(0L) }
    val updates = remember(context) { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(context) {
        for (ignored in updates) {
            val revision = selectionRevision
            val cached = snapshot
            val loaded = withContext(Dispatchers.IO) {
                val repository = cached?.repository ?: LanguageSettingsRepository(context)
                val locales = cached?.locales ?: repository.supportedLocales.sortedBy { it.getDisplayName(it).lowercase(it) }
                val labels = cached?.labels ?: locales.map { locale ->
                    locale.getDisplayName(locale).replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase(locale) else it.toString()
                    }
                }
                LanguagePreferenceSnapshot(context, repository, locales, labels, repository.selectedLocale())
            }
            if (revision == selectionRevision) {
                snapshot = loaded
                cachedLanguagePreference = loaded
            }
        }
    }
    LaunchedEffect(configuration) { updates.trySend(Unit) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, updates) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) updates.trySend(Unit)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val current = snapshot
    val locales = current?.locales.orEmpty()
    val systemLabel = stringResource(R.string.settings_language_system)
    val labels = if (current == null) listOf(stringResource(R.string.maple_state_loading)) else listOf(systemLabel) + current.labels
    val selectedIndex = current?.selectedLocale?.let { selected ->
        locales.indexOfFirst { LocaleList.matchesLanguageAndScript(it, selected) } + 1
    } ?: 0
    val onSelect: (Int) -> Unit = { index ->
        if (current != null && index in labels.indices) {
            val selected = if (index == 0) null else locales[index - 1]
            if (selected != current.selectedLocale) {
                // LocaleManager 写入保留在界面线程；不再紧接着同步回读 Binder。
                current.repository.selectLocale(selected)
                selectionRevision += 1L
                current.copy(selectedLocale = selected).also {
                    snapshot = it
                    cachedLanguagePreference = it
                }
                updates.trySend(Unit)
            }
        }
    }

    GlassDropdownPreference(
        title = stringResource(R.string.settings_language),
        items = labels,
        selectedIndex = selectedIndex,
        backdrop = currentGlassOverlayBackdrop(),
        startAction = startAction,
        onSelectedIndexChange = onSelect,
        enabled = current != null,
    )
}
