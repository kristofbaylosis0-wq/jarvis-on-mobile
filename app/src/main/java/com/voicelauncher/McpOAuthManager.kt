package com.voicelauncher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Zero-dependency OAuth 2.1 + PKCE (S256) manager for remote Streamable HTTP MCP servers.
 *
 * Implements:
 * - RFC 9728 Protected Resource Metadata discovery (via WWW-Authenticate or well-known URL)
 * - RFC 8414 Authorization Server Metadata discovery (+ OpenID Connect fallback)
 * - Client ID resolution: pre-registered clientId -> Dynamic Client Registration (RFC 7591)
 * - Mandatory PKCE (S256), CSRF state verification, and issuer binding
 * - Automatic refresh_token rotation & step-up scope parsing
 *
 * Security:
 * - Enforces HTTPS for all remote endpoints (HTTP allowed only for localhost dev)
 * - Rejects embedded URL credentials and redirect-following on auth/token requests
 * - Stores access/refresh tokens via Android Keystore AES-GCM (delegated to [McpStore])
 */
object McpOAuthManager {

    const val REDIRECT_URI = "jarvismobile://oauth/callback"
    private const val PREFS_PENDING = "jarvis_mcp_oauth_pending"
    private const val TIMEOUT_MS = 20_000

    private val refreshMutexes = ConcurrentHashMap<String, Mutex>()
    private val secureRandom = SecureRandom()

    data class AuthChallenge(
        val resourceMetadataUrl: String? = null,
        val scope: String? = null,
        val error: String? = null
    )

    data class AuthServerMetadata(
        val issuer: String,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String? = null,
        val scopesSupported: List<String> = emptyList()
    )

    data class OAuthTokenSet(
        val accessToken: String,
        val refreshToken: String? = null,
        val expiresAtMs: Long? = null,
        val scope: String? = null,
        val clientId: String,
        val tokenEndpoint: String,
        val issuer: String
    )

    data class PendingAuthState(
        val serverId: String,
        val state: String,
        val codeVerifier: String,
        val clientId: String,
        val tokenEndpoint: String,
        val issuer: String,
        val resource: String,
        val scope: String?
    )

    /**
     * Parses RFC 6750 `WWW-Authenticate: Bearer ...` header for `resource_metadata`, `scope`, and `error`.
     */
    fun parseWwwAuthenticate(header: String?): AuthChallenge {
        if (header.isNullOrBlank()) return AuthChallenge()
        val resMeta = Regex("""resource_metadata="([^"]+)"""").find(header)?.groupValues?.getOrNull(1)
        val scope = Regex("""scope="([^"]+)"""").find(header)?.groupValues?.getOrNull(1)
        val error = Regex("""error="([^"]+)"""").find(header)?.groupValues?.getOrNull(1)
        return AuthChallenge(
            resourceMetadataUrl = resMeta,
            scope = scope,
            error = error
        )
    }

    /**
     * Starts an OAuth 2.1 + PKCE sign-in flow for [server].
     * Discovers metadata, resolves a client ID, saves pending PKCE state, and opens the browser.
     */
    suspend fun beginAuthorization(
        ctx: Context,
        server: McpServerConfig,
        challenge: AuthChallenge? = null,
        preRegisteredClientId: String? = null,
        extraScopes: String? = null
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val resourceUrl = McpStore.validateEndpoint(server.endpoint)
            val authServerUrl = discoverAuthServerUrl(resourceUrl, challenge?.resourceMetadataUrl)
            val metadata = discoverAuthServerMetadata(authServerUrl)

            // Resolve client ID: explicit pre-registered -> Dynamic Client Registration
            val clientId = preRegisteredClientId?.trim()?.takeIf { it.isNotEmpty() }
                ?: registerClientDynamically(metadata)
                ?: throw IllegalStateException(
                    "This server does not support Dynamic Client Registration. Enter a Client ID in Setup."
                )

            val codeVerifier = randomUrlSafe(32)
            val codeChallenge = sha256Base64Url(codeVerifier)
            val state = randomUrlSafe(24)

            val mergedScope = mergeScopes(
                existing = challenge?.scope,
                additional = extraScopes
            ) ?: metadata.scopesSupported.takeIf { it.isNotEmpty() }?.joinToString(" ")

            savePendingState(
                ctx,
                PendingAuthState(
                    serverId = server.id,
                    state = state,
                    codeVerifier = codeVerifier,
                    clientId = clientId,
                    tokenEndpoint = metadata.tokenEndpoint,
                    issuer = metadata.issuer,
                    resource = resourceUrl,
                    scope = mergedScope
                )
            )

            val authUri = Uri.parse(metadata.authorizationEndpoint).buildUpon()
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("code_challenge", codeChallenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .appendQueryParameter("resource", resourceUrl)
                .apply {
                    if (!mergedScope.isNullOrBlank()) {
                        appendQueryParameter("scope", mergedScope)
                    }
                }
                .build()

            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_VIEW, authUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
            }
            authUri
        }
    }

    /**
     * Completes the OAuth 2.1 + PKCE flow when Android delivers `jarvismobile://oauth/callback`.
     * Returns the authenticated server ID and fresh [OAuthTokenSet].
     */
    suspend fun handleRedirectIntent(
        ctx: Context,
        intent: Intent?
    ): Result<Pair<String, OAuthTokenSet>> = withContext(Dispatchers.IO) {
        runCatching {
            val data = intent?.data
                ?: throw IllegalArgumentException("Missing OAuth redirect URI.")
            require(data.scheme == "jarvismobile" && data.host == "oauth" && data.path == "/callback") {
                "Unexpected OAuth callback URI."
            }

            val oauthError = data.getQueryParameter("error")
            if (!oauthError.isNullOrBlank()) {
                val desc = data.getQueryParameter("error_description").orEmpty()
                clearPendingState(ctx)
                throw IllegalStateException("OAuth denied ($oauthError): $desc".trim())
            }

            val code = data.getQueryParameter("code")
                ?: throw IllegalStateException("OAuth callback missing authorization code.")
            val returnedState = data.getQueryParameter("state")
                ?: throw IllegalStateException("OAuth callback missing state parameter.")

            val pending = loadPendingState(ctx)
                ?: throw IllegalStateException("No pending OAuth session found. Please retry sign-in.")
            clearPendingState(ctx)

            if (!constantTimeEquals(pending.state, returnedState)) {
                throw SecurityException("OAuth state mismatch — aborting sign-in.")
            }

            // RFC 9207 issuer check when the server includes `iss`
            val returnedIssuer = data.getQueryParameter("iss")
            if (!returnedIssuer.isNullOrBlank() && returnedIssuer != pending.issuer) {
                throw SecurityException("OAuth issuer mismatch — aborting sign-in.")
            }

            val tokenSet = exchangeCodeForTokens(pending, code)
            McpStore.setAuthToken(ctx, pending.serverId, tokenSet.accessToken)
            McpStore.saveOAuthMetadata(ctx, pending.serverId, tokenSet)
            pending.serverId to tokenSet
        }
    }

    /**
     * Returns a valid access token for [serverId], refreshing automatically if expired or expiring soon.
     */
    suspend fun getValidAccessToken(ctx: Context, serverId: String): String =
        withContext(Dispatchers.IO) {
            val mutex = refreshMutexes.getOrPut(serverId) { Mutex() }
            mutex.withLock {
                val meta = McpStore.getOAuthMetadata(ctx, serverId)
                    ?: return@withLock McpStore.getAuthToken(ctx, serverId)

                val now = System.currentTimeMillis()
                val expiresAt = meta.expiresAtMs
                val needsRefresh = expiresAt != null && now >= (expiresAt - 60_000L)
                if (!needsRefresh) {
                    return@withLock meta.accessToken
                }

                val refreshToken = meta.refreshToken
                if (refreshToken.isNullOrBlank()) {
                    return@withLock meta.accessToken
                }

                val refreshed = runCatching { refreshTokens(meta, refreshToken) }.getOrNull()
                    ?: return@withLock meta.accessToken

                McpStore.setAuthToken(ctx, serverId, refreshed.accessToken)
                McpStore.saveOAuthMetadata(ctx, serverId, refreshed)
                refreshed.accessToken
            }
        }

    // --- Discovery helpers ---

    private fun discoverAuthServerUrl(resourceUrl: String, hintUrl: String?): String {
        val candidates = buildList {
            if (!hintUrl.isNullOrBlank()) add(hintUrl.trim())
            val u = URL(resourceUrl)
            val origin = "${u.protocol}://${u.authority}"
            add("$origin/.well-known/oauth-protected-resource${u.path.trimEnd('/')}")
            add("$origin/.well-known/oauth-protected-resource")
        }

        for (candidate in candidates) {
            val safe = runCatching { McpStore.validateEndpoint(candidate) }.getOrNull() ?: continue
            val json = httpGetJson(safe).getOrNull() ?: continue
            val servers = json.optJSONArray("authorization_servers")
            val first = servers?.optString(0)?.trim()
            if (!first.isNullOrBlank()) {
                return McpStore.validateEndpoint(first)
            }
        }

        // Fallback to resource origin (older MCP servers)
        val u = URL(resourceUrl)
        return "${u.protocol}://${u.authority}"
    }

    private fun discoverAuthServerMetadata(authServerUrl: String): AuthServerMetadata {
        val u = URL(authServerUrl)
        val origin = "${u.protocol}://${u.authority}"
        val path = u.path.trimEnd('/')
        val candidates = listOf(
            "$origin/.well-known/oauth-authorization-server$path",
            "$origin/.well-known/oauth-authorization-server",
            "$origin/.well-known/openid-configuration$path",
            "$origin/.well-known/openid-configuration"
        )

        for (url in candidates) {
            val json = httpGetJson(url).getOrNull() ?: continue
            val authEp = json.optString("authorization_endpoint").trim()
            val tokenEp = json.optString("token_endpoint").trim()
            val issuer = json.optString("issuer").trim().ifEmpty { authServerUrl }
            if (authEp.isBlank() || tokenEp.isBlank()) continue

            val scopes = mutableListOf<String>()
            json.optJSONArray("scopes_supported")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(scopes::add)
                }
            }
            return AuthServerMetadata(
                issuer = McpStore.validateEndpoint(issuer),
                authorizationEndpoint = McpStore.validateEndpoint(authEp),
                tokenEndpoint = McpStore.validateEndpoint(tokenEp),
                registrationEndpoint = json.optString("registration_endpoint")
                    .trim()
                    .takeIf { it.isNotBlank() }
                    ?.let(McpStore::validateEndpoint),
                scopesSupported = scopes
            )
        }
        throw IllegalStateException("Could not discover OAuth 2.1 metadata at $authServerUrl.")
    }

    private fun registerClientDynamically(metadata: AuthServerMetadata): String? {
        val regEp = metadata.registrationEndpoint ?: return null
        val payload = JSONObject()
            .put("client_name", "Jarvis on Mobile")
            .put("redirect_uris", JSONArray().put(REDIRECT_URI))
            .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", JSONArray().put("code"))
            .put("token_endpoint_auth_method", "none")

        val res = httpPostJson(regEp, payload).getOrNull() ?: return null
        return res.optString("client_id").trim().takeIf { it.isNotBlank() }
    }

    // --- Token exchange & refresh ---

    private fun exchangeCodeForTokens(pending: PendingAuthState, code: String): OAuthTokenSet {
        val form = mapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "client_id" to pending.clientId,
            "code_verifier" to pending.codeVerifier,
            "resource" to pending.resource
        )
        val json = httpPostForm(pending.tokenEndpoint, form).getOrThrow()
        val access = json.optString("access_token").trim()
        require(access.isNotBlank()) { "Token endpoint returned no access_token." }
        val expiresIn = if (json.has("expires_in")) json.optLong("expires_in", 0L) else 0L
        return OAuthTokenSet(
            accessToken = access,
            refreshToken = json.optString("refresh_token").trim().takeIf { it.isNotBlank() },
            expiresAtMs = if (expiresIn > 0L) System.currentTimeMillis() + expiresIn * 1000L else null,
            scope = json.optString("scope").trim().takeIf { it.isNotBlank() } ?: pending.scope,
            clientId = pending.clientId,
            tokenEndpoint = pending.tokenEndpoint,
            issuer = pending.issuer
        )
    }

    private fun refreshTokens(meta: OAuthTokenSet, refreshToken: String): OAuthTokenSet {
        val form = mapOf(
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
            "client_id" to meta.clientId
        )
        val json = httpPostForm(meta.tokenEndpoint, form).getOrThrow()
        val access = json.optString("access_token").trim()
        require(access.isNotBlank()) { "Refresh endpoint returned no access_token." }
        val expiresIn = if (json.has("expires_in")) json.optLong("expires_in", 0L) else 0L
        return meta.copy(
            accessToken = access,
            refreshToken = json.optString("refresh_token").trim().takeIf { it.isNotBlank() } ?: refreshToken,
            expiresAtMs = if (expiresIn > 0L) System.currentTimeMillis() + expiresIn * 1000L else null,
            scope = json.optString("scope").trim().takeIf { it.isNotBlank() } ?: meta.scope
        )
    }

    // --- Bounded HTTPS helpers ---

    private fun httpGetJson(url: String): Result<JSONObject> = runCatching {
        val safe = McpStore.validateEndpoint(url)
        val conn = (URL(safe).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            require(code in 200..299) { "HTTP $code: ${body.take(200)}" }
            JSONObject(body.trim())
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPostJson(url: String, payload: JSONObject): Result<JSONObject> = runCatching {
        val safe = McpStore.validateEndpoint(url)
        val conn = (URL(safe).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            require(code in 200..299) { "HTTP $code: ${body.take(200)}" }
            JSONObject(body.trim())
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPostForm(url: String, fields: Map<String, String>): Result<JSONObject> = runCatching {
        val safe = McpStore.validateEndpoint(url)
        val encoded = fields.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val conn = (URL(safe).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(encoded) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            require(code in 200..299) { "OAuth token error HTTP $code: ${body.take(220)}" }
            JSONObject(body.trim())
        } finally {
            conn.disconnect()
        }
    }

    // --- Crypto & pending state ---

    private fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    private fun mergeScopes(existing: String?, additional: String?): String? {
        val set = linkedSetOf<String>()
        existing?.split(Regex("""\s+"""))?.filter { it.isNotBlank() }?.let(set::addAll)
        additional?.split(Regex("""\s+"""))?.filter { it.isNotBlank() }?.let(set::addAll)
        return set.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private fun savePendingState(ctx: Context, p: PendingAuthState) {
        val json = JSONObject()
            .put("serverId", p.serverId)
            .put("state", p.state)
            .put("codeVerifier", p.codeVerifier)
            .put("clientId", p.clientId)
            .put("tokenEndpoint", p.tokenEndpoint)
            .put("issuer", p.issuer)
            .put("resource", p.resource)
            .put("scope", p.scope ?: "")
        ctx.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE)
            .edit()
            .putString("pending", json.toString())
            .apply()
    }

    private fun loadPendingState(ctx: Context): PendingAuthState? {
        val raw = ctx.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE)
            .getString("pending", null) ?: return null
        return runCatching {
            val j = JSONObject(raw)
            PendingAuthState(
                serverId = j.getString("serverId"),
                state = j.getString("state"),
                codeVerifier = j.getString("codeVerifier"),
                clientId = j.getString("clientId"),
                tokenEndpoint = j.getString("tokenEndpoint"),
                issuer = j.getString("issuer"),
                resource = j.getString("resource"),
                scope = j.optString("scope").takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    private fun clearPendingState(ctx: Context) {
        ctx.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE)
            .edit()
            .remove("pending")
            .apply()
    }
}
