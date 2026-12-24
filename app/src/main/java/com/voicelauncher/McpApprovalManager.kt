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
 * User decision from the Stark-HUD MCP Permission dialog:
 * - [AllowOnce]: Run this single tool call.
 * - [AllowAlways]: Run and remember this tool as low-risk trusted in [McpStore].
 * - [DenyWithInstruction]: Block the call and return optional guidance to Jarvis.
 */
sealed class McpApprovalDecision {
    object AllowOnce : McpApprovalDecision()
    object AllowAlways : McpApprovalDecision()
    data class DenyWithInstruction(val instruction: String = "") : McpApprovalDecision()
}

/**
 * App-enforced approval gate for MCP tool execution.
 * Fails closed: if no UI handler is attached or the user doesn't respond in time,
 * the tool call is denied automatically.
 */
object McpApprovalManager {
    private const val DEFAULT_TIMEOUT_MS = 60_000L

    @Volatile
    var handler: ((request: McpApprovalRequest, onDecision: (McpApprovalDecision) -> Unit) -> Unit)? = null

    suspend fun requestApproval(
        request: McpApprovalRequest,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): McpApprovalDecision {
        val activeHandler = handler ?: return McpApprovalDecision.DenyWithInstruction()
        val deferred = CompletableDeferred<McpApprovalDecision>()
        return try {
            activeHandler(request) { decision ->
                if (!deferred.isCompleted) deferred.complete(decision)
            }
            withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: McpApprovalDecision.DenyWithInstruction("Approval timed out.")
        } catch (_: Throwable) {
            McpApprovalDecision.DenyWithInstruction()
        }
    }
}
