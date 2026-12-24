package com.voicelauncher

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pending user approval request for a remote MCP tool invocation.
 */
data class McpApprovalRequest(
    val serverId: String,
    val serverName: String,
    val toolName: String,
    val namespacedName: String,
    val argumentsJson: String
)

/**
 * App-enforced approval gate for MCP tool execution.
 * Fails closed: if no UI handler is attached or the user doesn't respond in time,
 * the tool call is denied automatically.
 */
object McpApprovalManager {
    private const val DEFAULT_TIMEOUT_MS = 60_000L

    @Volatile
    var handler: ((request: McpApprovalRequest, decision: (approved: Boolean) -> Unit) -> Unit)? = null

    suspend fun requestApproval(
        request: McpApprovalRequest,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): Boolean {
        val activeHandler = handler ?: return false
        val deferred = CompletableDeferred<Boolean>()
        return try {
            activeHandler(request) { approved ->
                if (!deferred.isCompleted) deferred.complete(approved)
            }
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        } catch (_: Throwable) {
            false
        }
    }
}
