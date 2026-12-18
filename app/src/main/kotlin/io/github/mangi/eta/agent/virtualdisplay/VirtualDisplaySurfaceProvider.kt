package io.github.mangi.eta.agent.virtualdisplay

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.agent.accessibility.AccessibilityProtectionProtocol

/** Separate from accessibility health: only consumes one short-lived Surface capability. */
class VirtualDisplaySurfaceProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (Binder.getCallingUid() !in setOf(0, 1000, 2000) ||
            method != AccessibilityProtectionProtocol.VIRTUAL_DISPLAY_SURFACE_METHOD ||
            !AccessibilityProtectionProtocol.hasSupportedVersion(extras)) return Bundle.EMPTY
        val token = extras?.getString(AccessibilityProtectionProtocol.EXTRA_SURFACE_TOKEN).orEmpty()
        val entry = VirtualDisplaySurfaceRegistry.consumeEntry(token) ?: return Bundle.EMPTY
        return AccessibilityProtectionProtocol.request().apply {
            putParcelable(AccessibilityProtectionProtocol.EXTRA_SURFACE, entry.surface)
            entry.control?.let { control ->
                // The bootstrap owner closes this sending FD only after READY proves it was received.
                putParcelable(VirtualDisplayCommandMain.CONTROL_SOCKET_KEY, control)
            }
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0

    companion object {
        internal const val AUTHORITY = BuildConfig.APPLICATION_ID + ".virtual_display"
    }
}
