# Remote MCP Support (Streamable HTTP)

Jarvis on Mobile includes a zero-dependency **remote MCP client over Streamable HTTP** (`JSON-RPC 2.0`, supporting both `application/json` and `text/event-stream` SSE responses).

> **Android only.** This implementation uses `HttpURLConnection`, Android Keystore AES-GCM, and Kotlin coroutines with no extra Gradle dependencies.

## Security Model
- **Encrypted credentials:** Bearer auth tokens are encrypted with **Android Keystore (`AES/GCM/NoPadding`)** in `McpStore.kt` and never logged.
- **Disabled by default:** Newly added servers start with `enabled = false`. Disabled servers are never contacted and their tools are never exposed to the AI model.
- **HTTPS required:** Remote endpoints must use `https://`. Plain `http://` is permitted only for `localhost`, `127.0.0.1`, or `::1` during local development. Embedded URL credentials (`user:pass@host`) are rejected.
- **Strict namespacing:** Remote tools are exposed as `mcp__<server_id>__<tool_name>` so they cannot shadow built-in Jarvis tools.
- **App-enforced approval (fail-closed):** Servers default to `requireApproval = true`. Before invoking a tool, `McpApprovalManager` waits for user approval (60s timeout) and **denies** the call automatically if no UI approval handler is registered or the user declines.
- **Bounded responses:** Responses are capped at 1 MB and tool output sent back to the model is capped at 4,000 characters.

## Files Added
- `McpStore.kt` — Persistent server list + Keystore-encrypted auth tokens + endpoint validation.
- `McpClient.kt` — Streamable HTTP client (`initialize`, `notifications/initialized`, `tools/list`, `tools/call`) with `Mcp-Session-Id` tracking.
- `McpApprovalManager.kt` — Fail-closed `suspend` approval bridge for the Android UI.
- `McpManager.kt` — Tool discovery, namespacing, merging with built-in tools, and approval-gated dispatch.

## Wiring Into `JarvisAgent.kt` & `MainActivity.kt`
1. In `JarvisAgent.handleUserRequest(...)`:
   ```kotlin
   val builtInTools = JSONArray(RustBridge.nativeGetToolsJson())
   val toolsArray = McpManager.mergeWithBuiltInTools(context, builtInTools)
   ```
2. In `JarvisAgent.executeTool(...)`:
   ```kotlin
   if (McpManager.isMcpTool(name)) {
       return McpManager.executeTool(context, name, args)
   }
   ```
3. In `MainActivity.onCreate(...)` (register the approval dialog so MCP calls can prompt the user):
   ```kotlin
   McpApprovalManager.handler = { req, decision ->
       runOnUiThread {
           AlertDialog.Builder(this)
               .setTitle("Approve MCP Tool?")
               .setMessage("${req.serverName}\nTool: ${req.toolName}\nArgs: ${req.argumentsJson}")
               .setPositiveButton("Allow") { _, _ -> decision(true) }
               .setNegativeButton("Deny") { _, _ -> decision(false) }
               .setOnCancelListener { decision(false) }
               .show()
       }
   }
   ```
