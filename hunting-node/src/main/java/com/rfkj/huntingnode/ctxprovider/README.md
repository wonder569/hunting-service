# 独立的动态 MCP 工具链（新设计）

`DynamicToolDefinition` 的 `name`、`description`、`inputSchema` 必须由外部定义源直接提供，脚本只包含执行逻辑；不可通过运行脚本提取元数据，否则无法保证注册/列举零编译。

定义源注入 `DynamicMcpToolPublisher` 并调用 `register(definition)` / `unregister(name)`。发布器将元数据同步到现有 MCP Server；调用 handler 分发给 `ToolRegistry`，首次调用时编译。直接使用 `ToolRegistry.register` 只更新内存注册表，不会在 MCP Server 发布工具。`DynamicToolCallbackProvider` 是可选的 Spring AI 快照视图，不替代 SDK 的动态 `addTool/removeTool`。

缓存采用按定义更新创建新槽的单飞缓存和按源码哈希 + import 白名单的编译缓存。定义级失败缓存可在重新注册后恢复；更新期间已获得旧槽的调用仍使用旧定义。`NodeToolInvoker` 使用与旧加载器相同的节点执行槽和浏览器上下文逻辑，但因旧 `invoke` 方法为 private，**并非调用旧方法本身**，也未修改旧加载器。

**尚未实现/不能据此宣称安全**：`ScriptPolicy.timeoutMs`、`readOnly`、`maxOutputBytes` 目前仅作为元数据，节点 `runSync` 不接受超时参数，未执行这些限制；编译超时、异步预热、LRU 卸载、Micrometer 指标与审计持久化也未接入。`SecureASTCustomizer` 只限制 import 和部分语法，不能阻止 Groovy/反射/对象图绕过；不可信脚本必须由独立进程/容器资源隔离、能力受限的服务门面及操作级鉴权保护。编译 class 缓存为进程生命周期缓存，工具规模无界时需增加租户隔离与容量/卸载策略。请勿向新工具注入全功能 Spring 容器。
