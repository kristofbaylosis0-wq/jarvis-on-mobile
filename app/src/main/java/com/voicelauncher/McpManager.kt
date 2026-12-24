package com.voicelauncher

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Coordinates enabled remote MCP servers:
 * - Discovers and caches tools with strict `mcp__<server_id>__<tool_name>` namespacing
 * - Never exposes tools from disabled servers
 * - Respects per-tool "Yes and always (low)" allowlist stored in [McpStore]
 * - Uses auto-refreshing OAuth 2.1 tokens via [McpOAuthManager] when configured
 * - Enforces app-side user approval via [McpApprovalManager] before invoking tools
 */
object McpManager {
    private const val NAMESPACE_PREFIX = "mcp__"

    data class DiscoveredTool(
        val namespacedName: String,
        val serverId: String,
        val serverName: String,
        val toolName: String,
        val description: String,
        val inputSchema: JSONObject
    )

    @Volatile
    private var toolCache: Map<String, DiscoveredTool> = emptyMap()

    fun isMcpTool(name: String): Boolean = name.startsWith(NAMESPACE_PREFIX)

    fun buildNamespace(serverId: String, toolName: String): String {
        val safeServer = McpStore.sanitizeId(serverId)
        val safeTool = toolName.lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_')
            .take(40)
            .ifEmpty { "tool" }
        return "$NAMESPACE_PREFIX${safeServer}__$safeTool"
    }

    suspend fun refreshTools(ctx: Context): JSONArray = withContext(Dispatchers.IO) {
        val enabledServers = McpStore.listServers(ctx).filter { it.enabled }
        val newMap = linkedMapOf<String, DiscoveredTool>()
        val openAiTools = JSONArray()

        for (server in enabledServers) {
            val token = McpOAuthManager.getValidAccessToken(ctx, server.id)
            val client = McpClient(server.endpoint, token, server.timeoutMs)
            val toolsRes = client.listTools()
            val toolsArr = toolsRes.getOrNull() ?: continue

            for (i in 0 until toolsArr.length()) {
                val t = toolsArr.optJSONObject(i) ?: continue
                val rawName = t.optString("name").trim()
                if (rawName.isBlank()) continue
                val namespaced = buildNamespace(server.id, rawName)
                val desc = "[MCP:${server.name}] ${t.optString("description")}".trim()
                val schema = t.optJSONObject("inputSchema")
                    ?: JSONObject().put("type", "object").put("properties", JSONObject())

                val discovered = DiscoveredTool(
                    namespacedName = namespaced,
                    serverId = server.id,
                    serverName = server.name,
                    toolName = rawName,
                    description = desc,
                    inputSchema = schema
                )
                newMap[namespaced] = discovered

                openAiTools.put(
                    JSONObject()
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", namespaced)
                                .put("description", desc)
                                .put("parameters", schema)
                        )
                )
            }
        }

        toolCache = newMap
        openAiTools
    }

    suspend fun executeTool(
        ctx: Context,
        namespacedName: String,
        arguments: JSONObject
    ): String = withContext(Dispatchers.IO) {
        val tool = toolCache[namespacedName]
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("error", "Unknown or unrefreshed MCP tool: $namespacedName")
                .toString()

        val server = McpStore.listServers(ctx).firstOrNull { it.id == tool.serverId }
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("error", "MCP server not found: ${tool.serverId}")
                .toString()

        if (!server.enabled) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", "MCP server '${server.name}' is disabled.")
                .toString()
        }

        val alreadyTrusted = McpStore.isToolAlwaysAllowed(ctx, tool.namespacedName)
        if (server.requireApproval && !alreadyTrusted) {
            val decision = McpApprovalManager.requestApproval(
                McpApprovalRequest(
                    serverId = server.id,
                    serverName = server.name,
                    toolName = tool.toolName,
                    namespacedName = tool.namespacedName,
                    argumentsJson = arguments.toString().take(800)
                )
            )
            when (decision) {
                McpApprovalDecision.AllowOnce -> Unit
                McpApprovalDecision.AllowAlways -> {
                    McpStore.allowToolAlways(ctx, tool.namespacedName)
                }
                is McpApprovalDecision.DenyWithInstruction -> {
                    val obj = JSONObject()
                        .put("ok", false)
                        .put("error", "User denied MCP tool '${tool.namespacedName}'.")
                    if (decision.instruction.isNotBlank()) {
                        obj.put("user_guidance", decision.instruction)
                    }
                    return@withContext obj.toString()
                }
            }
        }

        val token = McpOAuthManager.getValidAccessToken(ctx, server.id)
        val client = McpClient(server.endpoint, token, server.timeoutMs)
        val callRes = client.callTool(tool.toolName, arguments)
        callRes.getOrElse { err ->
            JSONObject()
                .put("ok", false)
                .put("error", "MCP call failed: ${err.message ?: err.javaClass.simpleName}")
                .toString()
        }
    }

    suspend fun mergeWithBuiltInTools(ctx: Context, builtInTools: JSONArray): JSONArray {
        val merged = JSONArray()
        for (i in 0 until builtInTools.length()) {
            merged.put(builtInTools.get(i))
        }
        val mcpTools = refreshTools(ctx)
        for (i in 0 until mcpTools.length()) {
            merged.put(mcpTools.get(i))
        }
        return merged
    }
}
