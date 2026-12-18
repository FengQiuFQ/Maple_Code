package io.github.mangi.eta.data.theme

import android.content.Context
import androidx.annotation.StringRes
import io.github.mangi.eta.R

/** 商店和云同步共用的失败分类；详细原因仍来自原始异常。 */
@StringRes
internal fun ThemeFailureReason.messageRes(): Int = when (this) {
    ThemeFailureReason.NETWORK -> R.string.theme_failure_network
    ThemeFailureReason.TIMEOUT -> R.string.theme_failure_timeout
    ThemeFailureReason.HTTP -> R.string.theme_failure_http
    ThemeFailureReason.ACCESS_DENIED -> R.string.theme_failure_access_denied
    ThemeFailureReason.MAINTENANCE -> R.string.theme_failure_maintenance
    ThemeFailureReason.CATALOG_INVALID -> R.string.theme_failure_catalog_invalid
    ThemeFailureReason.UNSUPPORTED_FORMAT -> R.string.theme_failure_unsupported_format
    ThemeFailureReason.PACKAGE_INVALID -> R.string.theme_failure_package_invalid
    ThemeFailureReason.CHECKSUM_MISMATCH -> R.string.theme_failure_checksum_mismatch
    ThemeFailureReason.TOO_LARGE -> R.string.theme_failure_too_large
    ThemeFailureReason.STORAGE -> R.string.theme_failure_storage
    ThemeFailureReason.SOURCE_URL_INVALID -> R.string.theme_failure_source_url_invalid
    ThemeFailureReason.SOURCE_DUPLICATE -> R.string.theme_failure_source_duplicate
    ThemeFailureReason.NOT_FOUND -> R.string.theme_failure_not_found
    ThemeFailureReason.UNKNOWN -> R.string.theme_failure_unknown
}

internal fun ThemeStoreException.describe(context: Context): String {
    val base = context.getString(reason.messageRes())
    val detail = detail?.trim()?.takeIf { it.isNotEmpty() } ?: return base
    return context.getString(R.string.theme_failure_with_detail, base, detail)
}
