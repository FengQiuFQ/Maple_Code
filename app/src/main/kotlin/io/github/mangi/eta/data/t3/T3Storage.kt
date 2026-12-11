package io.github.mangi.eta.data.t3

import android.content.Context
import io.github.mangi.eta.data.repository.McpSecretStore
import org.json.JSONObject

internal class T3Storage(context: Context) : T3AccountStorage {
    private val secrets = McpSecretStore(context.applicationContext)
    val preferences = context.applicationContext.getSharedPreferences("maple_t3", Context.MODE_PRIVATE)

    override fun readAccount(): T3Account? {
        val raw = secrets.bearerToken(ACCOUNT_SLOT) ?: return null
        return runCatching {
            val json = T3Protocol.parseJson(raw)
            val user = json.getString("user")
            val password = json.getString("pass")
            val deviceId = json.getString("imei")
            if (user.isBlank() || password.isBlank() || !deviceId.matches(Regex("[0-9a-f]{32}"))) null
            else T3Account(user, password, deviceId)
        }.getOrNull()
    }

    override fun writeAccount(account: T3Account) {
        val json = JSONObject().put("user", account.user).put("pass", account.password).put("imei", account.deviceId)
        secrets.setBearerToken(ACCOUNT_SLOT, json.toString())
    }

    override var syncedCore: String?
        get() = preferences.getString("synced_core_hash", null)
        set(value) { check(preferences.edit().putString("synced_core_hash", value).commit()) }

    private companion object {
        const val ACCOUNT_SLOT = "maple-t3-account-v1"
    }
}
