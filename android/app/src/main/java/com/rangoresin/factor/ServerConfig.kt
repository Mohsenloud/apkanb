package com.rangoresin.factor

import android.content.Context
import android.net.Uri
import java.util.Locale

enum class ServerSlot(val key: String) {
    PRIMARY("primary"),
    BACKUP("backup");

    companion object {
        fun fromKey(key: String?): ServerSlot {
            return if (key == BACKUP.key) BACKUP else PRIMARY
        }
    }
}

class ServerConfig(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var primaryUrl: String
        get() {
            val saved = prefs.getString(KEY_PRIMARY_URL, null)
            return normalizeHttpsUrl(saved ?: BuildConfig.DEFAULT_PRIMARY_URL)
                ?: BuildConfig.DEFAULT_PRIMARY_URL.trimEnd('/')
        }
        set(value) {
            val normalized = normalizeHttpsUrl(value)
            if (normalized != null) {
                prefs.edit().putString(KEY_PRIMARY_URL, normalized).apply()
            }
        }

    var backupUrl: String
        get() {
            val saved = prefs.getString(KEY_BACKUP_URL, null) ?: BuildConfig.DEFAULT_BACKUP_URL
            return normalizeHttpsUrl(saved) ?: ""
        }
        set(value) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) {
                prefs.edit().putString(KEY_BACKUP_URL, "").apply()
            } else {
                val normalized = normalizeHttpsUrl(trimmed)
                if (normalized != null) {
                    prefs.edit().putString(KEY_BACKUP_URL, normalized).apply()
                }
            }
        }

    var activeSlot: ServerSlot
        get() {
            val slot = ServerSlot.fromKey(prefs.getString(KEY_ACTIVE_SLOT, ServerSlot.PRIMARY.key))
            return if (slot == ServerSlot.BACKUP && backupUrl.isBlank()) {
                ServerSlot.PRIMARY
            } else {
                slot
            }
        }
        set(value) {
            val resolved = if (value == ServerSlot.BACKUP && backupUrl.isBlank()) {
                ServerSlot.PRIMARY
            } else {
                value
            }
            prefs.edit().putString(KEY_ACTIVE_SLOT, resolved.key).apply()
        }

    var autoFailover: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FAILOVER, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_FAILOVER, value).apply()
        }

    fun getActiveUrl(): String {
        return if (activeSlot == ServerSlot.BACKUP && backupUrl.isNotBlank()) {
            backupUrl
        } else {
            primaryUrl
        }
    }

    fun getAlternateSlot(): ServerSlot? {
        return if (activeSlot == ServerSlot.PRIMARY && backupUrl.isNotBlank()) {
            ServerSlot.BACKUP
        } else if (activeSlot == ServerSlot.BACKUP) {
            ServerSlot.PRIMARY
        } else {
            null
        }
    }

    fun getUrlForSlot(slot: ServerSlot): String {
        return if (slot == ServerSlot.BACKUP) backupUrl else primaryUrl
    }

    fun isTrustedUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "https") return false
        val targetHost = uri.host?.lowercase(Locale.ROOT) ?: return false
        val targetPort = effectivePort(uri)

        return listOf(primaryUrl, backupUrl)
            .filter { it.isNotBlank() }
            .any { candidate ->
                val parsed = Uri.parse(candidate)
                val candHost = parsed.host?.lowercase(Locale.ROOT) ?: return@any false
                candHost == targetHost && effectivePort(parsed) == targetPort
            }
    }

    private fun effectivePort(uri: Uri): Int {
        return if (uri.port != -1) uri.port else 443
    }

    companion object {
        private const val PREFS_NAME = "factor_saz_server_prefs"
        private const val KEY_PRIMARY_URL = "primary_url"
        private const val KEY_BACKUP_URL = "backup_url"
        private const val KEY_ACTIVE_SLOT = "active_slot"
        private const val KEY_AUTO_FAILOVER = "auto_failover"

        fun normalizeHttpsUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.any { it.isWhitespace() }) return null
            val uri = Uri.parse(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "https") return null
            if (!uri.userInfo.isNullOrEmpty()) return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (host.isBlank() || !host.contains(".")) return null

            val portPart = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
            val pathPart = uri.encodedPath?.trimEnd('/').orEmpty()
            return "https://$host$portPart$pathPart"
        }
    }
}
