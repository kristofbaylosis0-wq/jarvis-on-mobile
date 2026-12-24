package com.voicelauncher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Configuration for a remote MCP server using Streamable HTTP.
 * Servers are disabled by default and require approval for tool calls by default.
 */
data class McpServerConfig(
    val id: String,
    val name: String,
    val endpoint: String,
    val enabled: Boolean = false,
    val requireApproval: Boolean = true,
    val timeoutMs: Int = 20_000,
    val hasAuthToken: Boolean = false
)

/**
 * Android Keystore AES-GCM backed storage for remote MCP servers, credentials,
 * OAuth 2.1 metadata/refresh tokens, and per-tool "Yes and always (low)" allowlist entries.
 */
object McpStore {
    private const val PREFS_NAME = "jarvis_mcp_prefs"
    private const val KEY_SERVERS_JSON = "mcp_servers_v1"
    private const val KEY_ALLOWED_TOOLS = "mcp_allowed_tools_v1"
    private const val KEY_TOKEN_PREFIX = "mcp_token_v1_"
    private const val KEY_OAUTH_PREFIX = "mcp_oauth_v1_"
    private const val KEY_ALIAS = "jarvis_mcp_creds_v1"
    private const val ENC_PREFIX = "enc:"
    private const val GCM_IV_LEN = 12
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    fun sanitizeId(raw: String): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')
            .take(24)
        return cleaned.ifEmpty { "server" }
    }

    fun validateEndpoint(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "MCP endpoint URL cannot be empty." }
        val url = URL(trimmed)
        val proto = url.protocol.lowercase()
        val host = url.host.orEmpty()
        require(host.isNotBlank()) { "MCP endpoint must include a valid host." }
        val isLocalhost = host.equals("localhost", ignoreCase = true) ||
            host == "127.0.0.1" ||
            host == "::1"
        require(proto == "https" || (proto == "http" && isLocalhost)) {
            "Remote MCP endpoints must use HTTPS. HTTP is allowed only for localhost."
        }
        require(url.userInfo == null) {
            "MCP endpoint URL must not contain embedded credentials."
        }
        return trimmed
    }

    @Synchronized
    fun listServers(ctx: Context): List<McpServerConfig> {
        val prefs = sp(ctx)
        val raw = prefs.getString(KEY_SERVERS_JSON, "[]").orEmpty()
        val arr = try {
            JSONArray(raw)
        } catch (_: Throwable) {
            return emptyList()
        }
        val out = mutableListOf<McpServerConfig>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = sanitizeId(obj.optString("id"))
            val endpoint = obj.optString("endpoint").trim()
            if (endpoint.isBlank()) continue
            val tokenStored = prefs.getString(KEY_TOKEN_PREFIX + id, "").orEmpty()
            out.add(
                McpServerConfig(
                    id = id,
                    name = obj.optString("name", id).ifBlank { id },
                    endpoint = endpoint,
                    enabled = obj.optBoolean("enabled", false),
                    requireApproval = obj.optBoolean("requireApproval", true),
                    timeoutMs = obj.optInt("timeoutMs", 20_000).coerceIn(3_000, 60_000),
                    hasAuthToken = tokenStored.startsWith(ENC_PREFIX)
                )
            )
        }
        return out
    }

    @Synchronized
    fun upsertServer(
        ctx: Context,
        id: String,
        name: String,
        endpoint: String,
        enabled: Boolean = false,
        requireApproval: Boolean = true,
        timeoutMs: Int = 20_000,
        authToken: String? = null
    ): McpServerConfig {
        val safeId = sanitizeId(id)
        val safeEndpoint = validateEndpoint(endpoint)
        val existing = listServers(ctx).filterNot { it.id == safeId }.toMutableList()

        if (authToken != null) {
            setAuthToken(ctx, safeId, authToken)
        }

        val hasToken = sp(ctx).getString(KEY_TOKEN_PREFIX + safeId, "").orEmpty().startsWith(ENC_PREFIX)
        val config = McpServerConfig(
            id = safeId,
            name = name.trim().ifBlank { safeId },
            endpoint = safeEndpoint,
            enabled = enabled,
            requireApproval = requireApproval,
            timeoutMs = timeoutMs.coerceIn(3_000, 60_000),
            hasAuthToken = hasToken
        )
        existing.add(config)
        saveServers(ctx, existing)
        return config
    }

    @Synchronized
    fun setEnabled(ctx: Context, id: String, enabled: Boolean) {
        val safeId = sanitizeId(id)
        val updated = listServers(ctx).map {
            if (it.id == safeId) it.copy(enabled = enabled) else it
        }
        saveServers(ctx, updated)
    }

    @Synchronized
    fun setRequireApproval(ctx: Context, id: String, requireApproval: Boolean) {
        val safeId = sanitizeId(id)
        val updated = listServers(ctx).map {
            if (it.id == safeId) it.copy(requireApproval = requireApproval) else it
        }
        saveServers(ctx, updated)
    }

    @Synchronized
    fun removeServer(ctx: Context, id: String) {
        val safeId = sanitizeId(id)
        val remaining = listServers(ctx).filterNot { it.id == safeId }
        saveServers(ctx, remaining)
        sp(ctx).edit()
            .remove(KEY_TOKEN_PREFIX + safeId)
            .remove(KEY_OAUTH_PREFIX + safeId)
            .apply()
        val allowed = listAlwaysAllowedTools(ctx).filterNot { it.startsWith("mcp__${safeId}__") }.toSet()
        sp(ctx).edit().putStringSet(KEY_ALLOWED_TOOLS, allowed).apply()
    }

    // --- Per-tool "Yes and always (low)" permission allowlist ---

    @Synchronized
    fun listAlwaysAllowedTools(ctx: Context): Set<String> =
        sp(ctx).getStringSet(KEY_ALLOWED_TOOLS, emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun isToolAlwaysAllowed(ctx: Context, namespacedTool: String): Boolean =
        namespacedTool in listAlwaysAllowedTools(ctx)

    @Synchronized
    fun allowToolAlways(ctx: Context, namespacedTool: String) {
        val updated = listAlwaysAllowedTools(ctx).toMutableSet().apply { add(namespacedTool) }
        sp(ctx).edit().putStringSet(KEY_ALLOWED_TOOLS, updated).apply()
    }

    @Synchronized
    fun revokeToolAlways(ctx: Context, namespacedTool: String) {
        val updated = listAlwaysAllowedTools(ctx).toMutableSet().apply { remove(namespacedTool) }
        sp(ctx).edit().putStringSet(KEY_ALLOWED_TOOLS, updated).apply()
    }

    @Synchronized
    fun clearAllAlwaysAllowedTools(ctx: Context) {
        sp(ctx).edit().remove(KEY_ALLOWED_TOOLS).apply()
    }

    // --- Keystore AES-GCM OAuth 2.1 metadata persistence ---

    @Synchronized
    fun saveOAuthMetadata(ctx: Context, id: String, tokenSet: McpOAuthManager.OAuthTokenSet) {
        val safeId = sanitizeId(id)
        val json = JSONObject()
            .put("accessToken", tokenSet.accessToken)
            .put("refreshToken", tokenSet.refreshToken ?: "")
            .put("expiresAtMs", tokenSet.expiresAtMs ?: -1L)
            .put("scope", tokenSet.scope ?: "")
            .put("clientId", tokenSet.clientId)
            .put("tokenEndpoint", tokenSet.tokenEndpoint)
            .put("issuer", tokenSet.issuer)
            .toString()

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val packed = cipher.iv + cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        sp(ctx).edit()
            .putString(KEY_OAUTH_PREFIX + safeId, ENC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun getOAuthMetadata(ctx: Context, id: String): McpOAuthManager.OAuthTokenSet? {
        val safeId = sanitizeId(id)
        val stored = sp(ctx).getString(KEY_OAUTH_PREFIX + safeId, "").orEmpty()
        if (!stored.startsWith(ENC_PREFIX)) return null
        return try {
            val bytes = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LEN) {
                sp(ctx).edit().remove(KEY_OAUTH_PREFIX + safeId).apply()
                return null
            }
            val iv = bytes.copyOfRange(0, GCM_IV_LEN)
            val encrypted = bytes.copyOfRange(GCM_IV_LEN, bytes.size)
            val plain = Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
                String(doFinal(encrypted), Charsets.UTF_8)
            }
            val j = JSONObject(plain)
            McpOAuthManager.OAuthTokenSet(
                accessToken = j.getString("accessToken"),
                refreshToken = j.optString("refreshToken").takeIf { it.isNotBlank() },
                expiresAtMs = j.optLong("expiresAtMs", -1L).takeIf { it > 0L },
                scope = j.optString("scope").takeIf { it.isNotBlank() },
                clientId = j.getString("clientId"),
                tokenEndpoint = j.getString("tokenEndpoint"),
                issuer = j.getString("issuer")
            )
        } catch (_: AEADBadTagException) {
            sp(ctx).edit().remove(KEY_OAUTH_PREFIX + safeId).apply()
            null
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun clearOAuthMetadata(ctx: Context, id: String) {
        sp(ctx).edit().remove(KEY_OAUTH_PREFIX + sanitizeId(id)).apply()
    }

    @Synchronized
    fun setAuthToken(ctx: Context, id: String, token: String) {
        val safeId = sanitizeId(id)
        val trimmed = token.trim()
        if (trimmed.isBlank()) {
            sp(ctx).edit().remove(KEY_TOKEN_PREFIX + safeId).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val packed = cipher.iv + cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        sp(ctx).edit()
            .putString(KEY_TOKEN_PREFIX + safeId, ENC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun getAuthToken(ctx: Context, id: String): String {
        val safeId = sanitizeId(id)
        val prefs = sp(ctx)
        val stored = prefs.getString(KEY_TOKEN_PREFIX + safeId, "").orEmpty()
        if (stored.isBlank() || !stored.startsWith(ENC_PREFIX)) return ""

        return try {
            val payload = stored.removePrefix(ENC_PREFIX)
            val bytes = Base64.decode(payload, Base64.NO_WRAP)
            if (bytes.size <= GCM_IV_LEN) {
                prefs.edit().remove(KEY_TOKEN_PREFIX + safeId).apply()
                return ""
            }
            val iv = bytes.copyOfRange(0, GCM_IV_LEN)
            val encrypted = bytes.copyOfRange(GCM_IV_LEN, bytes.size)
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
                String(doFinal(encrypted), Charsets.UTF_8)
            }
        } catch (_: AEADBadTagException) {
            prefs.edit().remove(KEY_TOKEN_PREFIX + safeId).apply()
            ""
        } catch (_: IllegalArgumentException) {
            prefs.edit().remove(KEY_TOKEN_PREFIX + safeId).apply()
            ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun saveServers(ctx: Context, servers: List<McpServerConfig>) {
        val arr = JSONArray()
        for (s in servers) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("endpoint", s.endpoint)
                    .put("enabled", s.enabled)
                    .put("requireApproval", s.requireApproval)
                    .put("timeoutMs", s.timeoutMs)
            )
        }
        sp(ctx).edit().putString(KEY_SERVERS_JSON, arr.toString()).apply()
    }
}
