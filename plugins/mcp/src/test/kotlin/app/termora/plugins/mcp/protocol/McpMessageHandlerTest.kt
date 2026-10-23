package app.termora.plugins.mcp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 验证 initialize 响应的版本协商与 instructions 注册提示。
 * 验收用例见 specs/mcp-server-instructions/spec.md
 */
internal class McpMessageHandlerTest {

    private val handler = McpMessageHandler(McpToolRegistry)

    private fun initialize(protocolVersion: String?): JsonObject {
        val request = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "initialize")
            protocolVersion?.let { put("protocolVersion", it) }
        }
        val response = handler.handleMessage(session = null, message = request) as JsonObject
        return response["result"]!!.jsonObject
    }

    private fun instructionsOf(result: JsonObject): String? {
        return (result["instructions"] as? JsonPrimitive)?.contentOrNull
    }

    @Test
    fun `initialize returns instructions preferring exec_command`() {
        val result = initialize("2025-06-18")

        assertEquals("2025-06-18", (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull)

        // 注册提示非空，且核心指令是执行命令优先 exec_command
        val instructions = assertNotNull(instructionsOf(result), "instructions must be present and non-empty")
        assertTrue(instructions.isNotBlank())
        assertTrue("prefer exec_command" in instructions, "instructions should tell the model to prefer exec_command")
        assertTrue("send_keys" in instructions, "instructions should clarify when send_keys is appropriate")
    }

    @Test
    fun `initialize falls back to latest version and still carries instructions`() {
        val result = initialize("1999-01-01")

        assertEquals(
            McpMessageHandler.LATEST_PROTOCOL_VERSION,
            (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull,
        )
        assertTrue(instructionsOf(result).isNullOrBlank().not(), "instructions must survive version fallback")
    }
}
