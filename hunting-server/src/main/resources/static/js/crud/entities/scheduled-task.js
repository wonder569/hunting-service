export const scheduledTaskEntity = {
    title: '定时任务',
    label: row => row.title || '该任务',
    fields: done => done([
        { name: 'title', label: '任务名称', required: true },
        { name: 'cronExpression', label: 'Quartz Cron（含秒）', required: true, placeholder: '0 */5 * * * ?' },
        { name: 'timeZone', label: '时区', required: true },
        { name: 'enabled', label: '启用自动执行', type: 'checkbox' },
        { name: 'paramsJson', label: '参数（JSON 对象）', type: 'textarea', rows: 3, col: 12, required: true },
        { name: 'scriptContent', label: 'Groovy 脚本', type: 'code', rows: 18, col: 12, required: true,
          help: '上下文：params、task、out、mcpClient / mcpClients。脚本以应用权限执行，请勿输出密钥。' }
    ]),
    defaults: () => ({ cronExpression: '0 */5 * * * ?', timeZone: 'Asia/Shanghai', enabled: false,
        paramsJson: '{}', scriptContent: 'println "执行任务: ${task.title}"\n// return mcpClient.callTool(\'hunting-node\', \'hello-check\', [:])\nreturn [ok: true]' })
};
