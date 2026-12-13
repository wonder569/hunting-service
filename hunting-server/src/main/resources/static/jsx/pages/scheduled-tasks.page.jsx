/** 定时任务页面模块：执行提示 + 脚本上下文示例 + 任务列表。 */
import { Alert, Card, Collapse } from 'antd';
import scheduledTaskEntity from '../entities/scheduled-task.jsx';
import EntityTable from '../table/EntityTable.jsx';

const SCRIPT_EXAMPLE = [
    'println "开始执行 ${task.title}"',
    'println mcpClient.names()',
    '// 按 application.yml 中的 Server 名称选择连接；连接按需初始化。',
    "def tools = mcpClient.listTools('hunting-node')",
    'println tools',
    "return mcpClient.callTool('hunting-node', 'hello-check', [:])",
    "// 原始 SDK 客户端：mcpClient.client('other-server')"
].join('\n');

export default {
    render: function () {
        return (
            <>
                <Alert
                    type="warning"
                    showIcon
                    className="app-form-error"
                    message="Groovy 在服务端以应用权限执行，仅限可信管理员编辑。停用仅停止后续自动触发，不中断运行中的脚本。同一任务串行执行，错过的 Cron 不补跑；立即执行会进入 Quartz 队列。"
                />
                <EntityTable entity={scheduledTaskEntity} />
                <Card bordered={false} style={{ marginTop: 16 }}>
                    <Collapse
                        items={[{
                            key: 'example',
                            label: '脚本上下文与 MCP 调用示例',
                            children: (
                                <>
                                    <p>params：JSON 参数；task：任务 ID / 名称；out：日志输出；mcpClient / mcpClients：多服务器客户端。</p>
                                    <pre className="app-log-block">{SCRIPT_EXAMPLE}</pre>
                                    <p>Quartz Cron 示例：0 */5 * * * ?（每 5 分钟）；0 0 9 * * ?（每天 9 点）。</p>
                                </>
                            )
                        }]}
                    />
                </Card>
            </>
        );
    }
};
