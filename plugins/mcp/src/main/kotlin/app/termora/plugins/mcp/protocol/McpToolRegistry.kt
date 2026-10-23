package app.termora.plugins.mcp.protocol

import app.termora.plugins.mcp.terminal.McpTools
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory

/**
 * MCP 工具注册表：tools/list 与 tools/call
 */
internal object McpToolRegistry {
    private val log = LoggerFactory.getLogger(McpToolRegistry::class.java)

    /**
     * initialize 响应的 instructions：客户端会把它作为服务器使用说明交给模型。
     * 与工具列表同处维护，新增/更名工具涉及使用方式时须同步更新此文案
     */
    val SERVER_INSTRUCTIONS = """
        Termora exposes its terminal tabs as tools: call list_tabs first to get tab ids, then pass the id to any other tool.
        To execute a command ALWAYS prefer exec_command over typing it with send_keys: it returns clean output and (in exec mode) the exit code, and it works on background tabs.
        Reserve send_keys for what exec_command cannot do: answering interactive prompts (sudo password, y/n), sending control characters to a running program, or driving a TUI app.
        To follow long-running output use read_output; to see the actual screen (vim, htop) use read_terminal; for single-file transfers use upload_file / download_file.
    """.trimIndent()


    private class Tool(
        val name: String,
        val description: String,
        val inputSchema: JsonObject,
        val handler: (JsonObject) -> String,
    )

    private fun schema(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject {
        return buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject(block))
        }
    }

    private fun param(type: String, description: String): JsonObject {
        return buildJsonObject {
            put("type", type)
            put("description", description)
        }
    }

    private fun JsonObject.string(name: String): String? {
        return (this[name] as? JsonPrimitive)?.contentOrNull
    }

    private fun JsonObject.long(name: String): Long? {
        return (this[name] as? JsonPrimitive)?.content?.toLongOrNull()
    }

    private fun JsonObject.int(name: String): Int? {
        return (this[name] as? JsonPrimitive)?.content?.toIntOrNull()
    }

    private fun JsonObject.boolean(name: String, defaultValue: Boolean): Boolean {
        val primitive = this[name] as? JsonPrimitive ?: return defaultValue
        return primitive.content.toBooleanStrictOrNull() ?: defaultValue
    }

    private val tools = listOf(
        Tool(
            "list_tabs",
            "List all open terminal tabs in Termora with their id, title, protocol, host, port, username and active state, as a JSON array.\n" +
                "Every other tool addresses a tab by the id returned here — call this first when you don't have a tabId yet.",
            schema { },
            { _ -> McpTools.listTabs() },
        ),
        Tool(
            "read_terminal",
            "Read what a terminal tab currently displays: the last `rows` visible rows by default, or the entire scrollback buffer with full=true.\n" +
                "Use it to inspect full-screen / TUI applications (vim, htop, less) or the shell prompt; for the output of a command prefer exec_command or read_output, which return clean text without screen artifacts.",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
                put("full", param("boolean", "true to read the entire scrollback buffer, default false"))
                put("rows", param("integer", "Number of visible rows to read, default 50"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                val full = args.boolean("full", false)
                val rows = args.int("rows") ?: 50
                McpTools.readTerminal(tabId, full, rows)
            },
        ),
        Tool(
            "read_output",
            "Read the new output a terminal tab has produced since the last read here or the last exec_command with mode=terminal, without sending any input.\n" +
                "Use it to follow the progress of a long-running command instead of read_terminal. Returns once the output is quiet (no new output for quietMs) or waitMs elapses; returns \"(no new output)\" when nothing new arrived.",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
                put("waitMs", param("integer", "Max milliseconds to wait for output, default 5000"))
                put("quietMs", param("integer", "Return once no new output for this many milliseconds, default 300"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                val waitMs = args.long("waitMs") ?: 5_000L
                val quietMs = args.long("quietMs") ?: 300L
                McpTools.readOutput(tabId, waitMs, quietMs)
            },
        ),
        Tool(
            "exec_command",
            "Run a command in a terminal tab and get its output — the only command-execution tool.\n" +
                "mode=exec (default on SSH tabs): runs on the tab's SSH connection in a fresh shell, returns JSON {mode, exitCode, output, stderr}. " +
                "cd / env vars / venv do NOT persist between calls, and interactive prompts (sudo password, y/n) or TUI apps are not supported. " +
                "On timeout the exec channel is closed, which usually stops the remote command (detached processes may survive); the result contains timedOut=true.\n" +
                "mode=terminal (default on non-SSH tabs): types the command into the tab's interactive shell, returns JSON {mode, output} once the output is quiet — no exit code. " +
                "Session state (current directory, env vars, venv) persists across calls; interactive prompts and TUI work. " +
                "On timeout the command keeps running: poll read_output for more output and send_keys \"\\u0003\" (Ctrl+C) to interrupt.\n" +
                "Pass mode=terminal explicitly when the working directory or environment must persist, when a prompt is expected, or on non-SSH tabs. " +
                "Dangerous commands are blocked by the safety guard in Termora settings.",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
                put("command", param("string", "The command to execute"))
                put("mode", param("string", "auto (default): exec on SSH tabs, terminal on other tabs; exec: stateless SSH exec channel; terminal: stateful interactive shell"))
                put("timeoutMs", param("integer", "Max milliseconds to wait: exec mode 1000-600000 default 60000; terminal mode 0-30000, returns early once output is quiet"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                val command = args.string("command") ?: throw IllegalArgumentException("Missing required parameter: command")
                val mode = args.string("mode") ?: "auto"
                val timeoutMs = args.long("timeoutMs") ?: 60_000L
                McpTools.execCommand(tabId, command, timeoutMs, mode)
            },
        ),
        Tool(
            "send_keys",
            "Send raw keystrokes to a terminal tab without appending Enter — e.g. answer a password / y-n prompt, control a running program (\"\\u0003\" = Ctrl+C, \"\\u0004\" = Ctrl+D) or drive a TUI app.\n" +
                "To execute a command use exec_command instead. Dangerous content is checked by the safety guard in Termora settings.",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
                put("keys", param("string", "Raw keys to send, may contain control characters"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                val keys = args.string("keys") ?: throw IllegalArgumentException("Missing required parameter: keys")
                McpTools.sendKeys(tabId, keys)
            },
        ),
        Tool(
            "upload_file",
            "Upload a local file to the host of a terminal tab via SFTP, reusing the tab's existing SSH session — no transfer window opens.\n" +
                "Requires an SSH tab (use list_tabs / create_tab / open_host first). Only single files, no directories; an existing remote file is overwritten. Returns JSON {mode, from, to, bytes}.",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
                put("localPath", param("string", "Absolute path of the local file to upload"))
                put("remotePath", param("string", "Absolute path on the remote host (existing file is overwritten)"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                val localPath = args.string("localPath")
                    ?: throw IllegalArgumentException("Missing required parameter: localPath")
                val remotePath = args.string("remotePath")
                    ?: throw IllegalArgumentException("Missing required parameter: remotePath")
                McpTools.uploadFile(tabId, localPath, remotePath)
            },
        ),
        Tool(
            "download_file",
            "Download a file from the host of a terminal tab to the local machine via SFTP, reusing the tab's existing SSH session — no transfer window opens.\n" +
                "Requires an SSH tab (use list_tabs / create_tab / open_host first). Only single files, no directories; the local file is overwritten and its parent directory is created if missing. Returns JSON {mode, from, to, bytes}.",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
                put("remotePath", param("string", "Absolute path of the file on the remote host"))
                put("localPath", param("string", "Absolute path on this machine to write to (existing file is overwritten)"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                val remotePath = args.string("remotePath")
                    ?: throw IllegalArgumentException("Missing required parameter: remotePath")
                val localPath = args.string("localPath")
                    ?: throw IllegalArgumentException("Missing required parameter: localPath")
                McpTools.downloadFile(tabId, remotePath, localPath)
            },
        ),
        Tool(
            "create_tab",
            "Create a new terminal tab: protocol=local opens a local shell; protocol=ssh connects to a remote host with password authentication (if password is omitted the terminal prompts for it).\n" +
                "For hosts already saved in Termora prefer open_host — it reuses the full saved configuration (keys, proxies, jump hosts). Returns JSON with the new tab's id.",
            schema {
                put("protocol", param("string", "Connection protocol: local or ssh"))
                put("host", param("string", "Remote host address, required for ssh"))
                put("port", param("integer", "Remote host port, default 22 for ssh"))
                put("username", param("string", "Username for ssh"))
                put("password", param("string", "Password for ssh, omit to authenticate interactively in the terminal"))
            },
            { args ->
                McpTools.createTab(
                    protocol = args.string("protocol")
                        ?: throw IllegalArgumentException("Missing required parameter: protocol"),
                    host = args.string("host"),
                    port = args.int("port"),
                    username = args.string("username"),
                    password = args.string("password"),
                )
            },
        ),
        Tool(
            "list_hosts",
            "List the hosts saved in Termora (folders excluded) with id, name, protocol, host, port and username, as a JSON array.\n" +
                "Use it to find a host to open with open_host.",
            schema { },
            { _ -> McpTools.listHosts() },
        ),
        Tool(
            "open_host",
            "Open a saved Termora host by id, exact name or fuzzy name match, reusing its full saved configuration (authentication, proxy, jump hosts, etc.).\n" +
                "Prefer this over create_tab when the host is already saved. Returns JSON with the new tab's id.",
            schema {
                put("nameOrId", param("string", "Host name (exact or fuzzy match) or host id from list_hosts"))
            },
            { args ->
                val nameOrId = args.string("nameOrId")
                    ?: throw IllegalArgumentException("Missing required parameter: nameOrId")
                McpTools.openHost(nameOrId)
            },
        ),
        Tool(
            "close_tab",
            "Close a terminal tab and invalidate its id.\n" +
                "Use it to clean up tabs you created with create_tab / open_host once you are done. Returns \"OK\".",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                McpTools.closeTab(tabId)
            },
        ),
        Tool(
            "activate_tab",
            "Bring a terminal tab to the front so the user sees it.\n" +
                "Purely visual — exec_command, read_output and the other tools work on background tabs too. Returns \"OK\".",
            schema {
                put("tabId", param("string", "Terminal tab id from list_tabs"))
            },
            { args ->
                val tabId = args.string("tabId") ?: throw IllegalArgumentException("Missing required parameter: tabId")
                McpTools.activateTab(tabId)
            },
        ),
    )

    private val toolsByName = tools.associateBy { it.name }

    fun listTools(): JsonObject {
        return buildJsonObject {
            put("tools", buildJsonArray {
                for (tool in tools) {
                    add(buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("inputSchema", tool.inputSchema)
                    })
                }
            })
        }
    }

    /**
     * 执行工具调用。执行错误通过 isError:true 返回（MCP 规范），不使用 JSON-RPC 错误
     */
    fun call(params: JsonObject): JsonObject {
        val name = params.string("name")
        if (name.isNullOrBlank()) {
            return errorResult("Missing tool name")
        }

        val tool = toolsByName[name] ?: return errorResult("Unknown tool: $name")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())

        return try {
            okResult(tool.handler(arguments))
        } catch (e: Exception) {
            if (log.isErrorEnabled) {
                log.error("Unable to execute MCP tool: {}", name, e)
            }
            errorResult(e.message ?: e.toString())
        }
    }

    private fun okResult(text: String): JsonObject {
        return buildJsonObject {
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", text)
                })
            })
            put("isError", false)
        }
    }

    private fun errorResult(text: String): JsonObject {
        return buildJsonObject {
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", text)
                })
            })
            put("isError", true)
        }
    }
}
