# MCP 服务器注册提示（initialize instructions）

## 背景与目标

MCP 插件把 Termora 的终端标签页暴露给 AI 客户端。部分客户端在拿到工具列表后，会用
`send_keys` 往交互 shell 里"打字"执行命令，导致输出混入屏幕回显、拿不到退出码。
MCP 规范在 `initialize` 响应中提供了可选的 `instructions` 字段，专门用于向 AI 传达
服务器使用方式。目标：在握手（注册）时下发提示，核心指令为
**执行命令优先使用 `exec_command`**。

## 产品规则

1. `initialize` 响应必须包含非空 `instructions` 字符串字段（两个协议版本均适用）。
2. 提示的核心内容：执行命令一律优先 `exec_command`；`send_keys` 仅用于
   `exec_command` 做不到的事（应答交互提示、发控制字符、驱动 TUI）。
3. 提示必须与工具集同步维护：文案常量放在 `McpToolRegistry`（工具语义的唯一所有者），
   新增/更名工具涉及使用方式时须同步更新该常量。
4. 文案使用英文，与工具 description 保持一致；不承诺工具列表中不存在的功能。
5. `instructions` 不参与版本协商逻辑，只是握手响应的附加字段。

## 所有者

- 模块：`plugins/mcp`（policy 中已登记为 `plugin-mcp`，无新增依赖方向）
- 文案常量：`McpToolRegistry.SERVER_INSTRUCTIONS`
- 下发点：`McpMessageHandler.initialize`

## 接口

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "protocolVersion": "2025-06-18",
    "capabilities": { "tools": {} },
    "serverInfo": { "name": "termora", "version": "..." },
    "instructions": "…prefer exec_command…"
  }
}
```

## 验收用例

1. `initialize`（携带受支持的 protocolVersion）→ 响应 `result.instructions` 非空，
   且包含 `exec_command` 字样及"优先使用"语义。
2. `initialize`（携带不支持的 protocolVersion）→ 版本回退到最新版，
   `instructions` 依然存在。
3. `tools/list` 不受影响；现有工具及描述不变。
4. `:plugins:mcp:build` 编译通过，单测通过。
