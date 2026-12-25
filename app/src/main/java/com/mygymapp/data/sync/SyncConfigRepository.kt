package com.mygymapp.data.sync

import android.content.Context
import androidx.core.content.edit
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.mygymapp.data.util.AppLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the self-hosted server sync configuration: the Tailscale Serve HTTPS
 * hostname, the shared-secret bearer token, and whether sync is enabled.
 *
 * The store is encrypted at rest ([EncryptedSharedPreferences], Tink AES256 via the
 * Android Keystore) — the bearer is a long-lived credential that must survive on disk,
 * and plaintext `shared_prefs/sync_config.xml` already leaked into git history once
 * (see CHANGELOG Phase 106). See `docs/SYNC.md` for the full design. Same sensitivity
 * tier as `user_profile` (STORAGE.md).
 *
 * First-run migration: values from the legacy plaintext `sync_config` file (pre-Phase 107)
 * are copied into the encrypted store once, then the legacy file is deleted. If the
 * Keystore is unusable, it falls back to the plaintext file with a logged error rather than
 * bricking sync configuration; the next launch tries to move back to the encrypted store.
 */
@Singleton
class SyncConfigRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val appLogger: AppLogger,
) {
    companion object {
        private const val TAG = "SyncConfigRepository"
        private const val LEGACY_NAME = "sync_config"
        private const val STORE_NAME = "sync_config_enc"
    }

    private val prefs: SharedPreferences = openStore(context)

    private fun openStore(context: Context): SharedPreferences {
        val plain = context.getSharedPreferences(LEGACY_NAME, Context.MODE_PRIVATE)
        val encrypted = try {
            openEncrypted(context)
        } catch (e: Exception) {
            // Typical cause: the file was restored after an uninstall, which destroys its
            // Keystore key. It can never be read again, so replace it. Only when the plaintext
            // copy holds the config, though: the failure could also be a temporary Keystore one.
            if (!plain.hasServerConfig()) {
                appLogger.e(TAG, "Encrypted store unavailable, using plaintext fallback", e)
                return plain
            }
            appLogger.w(TAG, "Encrypted store unreadable (${e.javaClass.simpleName}), recreating it")
            try {
                context.deleteSharedPreferences(STORE_NAME)
                openEncrypted(context)
            } catch (e2: Exception) {
                appLogger.e(TAG, "Encrypted store unavailable, using plaintext fallback", e2)
                return plain
            }
        }
        return try {
            if (!encrypted.contains("serverUrl") && plain.all.isNotEmpty()) {
                if (!copySyncConfig(plain, encrypted)) {
                    appLogger.e(TAG, "Could not write the encrypted store, using plaintext fallback")
                    return plain
                }
                appLogger.i(TAG, "Migrated sync config to the encrypted store")
            }
            context.deleteSharedPreferences(LEGACY_NAME)
            encrypted
        } catch (e: Exception) {
            appLogger.e(TAG, "Encrypted store unavailable, using plaintext fallback", e)
            plain
        }
    }

    private fun openEncrypted(context: Context): SharedPreferences = EncryptedSharedPreferences.create(
        STORE_NAME,
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        context,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    /** Tailscale Serve hostname, e.g. `https://gym-server.tailnet-name.ts.net`. No trailing slash. */
    fun serverUrl(): String = prefs.getString("serverUrl", "") ?: ""

    /** Bearer token shared with the server, generated server-side (`openssl rand -hex 32`). */
    fun bearerToken(): String = prefs.getString("bearerToken", "") ?: ""

    /** Sync stays dormant until explicitly turned on, even if URL + token are filled in. */
    fun isEnabled(): Boolean = prefs.getBoolean("enabled", false)

    fun save(serverUrl: String, bearerToken: String, enabled: Boolean) {
        prefs.edit {
            putString("serverUrl", SyncUrlValidator.normalize(serverUrl))
            putString("bearerToken", bearerToken.trim())
            putBoolean("enabled", enabled)
        }
    }

    /**
     * Last `X-Manifest-SHA256` seen from `GET /v1/repo/tarball` — sent back as `?since=`
     * so an unchanged server answers with an empty tar. Cleared implicitly on server
     * change (a different URL makes the stored hash meaningless, but re-fetching a full
     * tarball once is harmless).
     */
    fun lastTarballManifestSha(): String = prefs.getString("tarballManifestSha", "") ?: ""

    fun setLastTarballManifestSha(sha: String) {
        prefs.edit {
            putString("tarballManifestSha", sha)
        }
    }

    /** True once both fields are non-blank — the minimum to attempt a send, regardless of [isEnabled]. */
    fun isConfigured(): Boolean = serverUrl().isNotBlank() && bearerToken().isNotBlank()
}

internal fun SharedPreferences.hasServerConfig(): Boolean =
    !getString("serverUrl", "").isNullOrBlank() && !getString("bearerToken", "").isNullOrBlank()

/**
 * Copies the sync config and reads it back. `false` means [from] is still the only good copy
 * and must not be deleted.
 */
internal fun copySyncConfig(from: SharedPreferences, to: SharedPreferences): Boolean {
    val url = from.getString("serverUrl", "") ?: ""
    val token = from.getString("bearerToken", "") ?: ""
    val enabled = from.getBoolean("enabled", false)
    val written = to.edit()
        .putString("serverUrl", url)
        .putString("bearerToken", token)
        .putBoolean("enabled", enabled)
        .putString("tarballManifestSha", from.getString("tarballManifestSha", "") ?: "")
        .commit()
    return written && to.getString("serverUrl", null) == url &&
        to.getString("bearerToken", null) == token && to.getBoolean("enabled", !enabled) == enabled
}
