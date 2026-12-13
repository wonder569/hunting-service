/** 定时任务实体：服务端 Quartz 调度的 Groovy 脚本任务。 */
import { boolTag } from '../ui/renderers.jsx';
import { apiJson, errorText } from '../core/http.js';
import { toast } from '../ui/message.js';
import { Button } from 'antd';
import ScheduleLogs from '../form/ScheduleLogs.jsx';

const scheduledTaskEntity = {
    key: 'scheduled-tasks',
    title: '定时任务',
    resource: '/admin/api/scheduled-tasks',
    dtUrl: '/admin/api/dt/scheduled-tasks',
    actionsWidth: 330,
    defaultSort: { field: 'id', order: 'descend' },
    label: function (row) {
        return row && row.title ? row.title : '该任务';
    },
    columns: [
        { title: 'ID', dataIndex: 'id', width: 70, sorter: true },
        { title: '任务名称', dataIndex: 'title', sorter: true },
        { title: 'Cron', dataIndex: 'cronExpression', sorter: true },
        { title: '时区', dataIndex: 'timeZone', width: 130, sorter: true },
        {
            title: '启用', dataIndex: 'enabled', width: 90, sorter: true,
            render: function (value) { return boolTag(value, { true: '启用', false: '停用' }); }
        }
    ],
    filters: [
        { name: 'title', label: '任务名称' },
        {
            name: 'enabled', label: '全部状态', type: 'select',
            options: [{ value: 'true', label: '启用' }, { value: 'false', label: '停用' }]
        }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'title', label: '任务名称', required: true },
            { name: 'cronExpression', label: 'Quartz Cron（含秒）', required: true, placeholder: '0 */5 * * * ?' },
            { name: 'timeZone', label: '时区', required: true },
            { name: 'enabled', label: '启用自动执行', type: 'checkbox' },
            { name: 'paramsJson', label: '参数（JSON 对象）', type: 'textarea', rows: 3, col: 12, required: true },
            { name: 'scriptContent', label: 'Groovy 脚本', type: 'code', rows: 18, col: 12, required: true,
              help: '上下文：params、task、out、mcpClient / mcpClients。脚本以应用权限执行，请勿输出密钥。' }
        ];
    },
    defaults: function () {
        return {
            cronExpression: '0 */5 * * * ?',
            timeZone: 'Asia/Shanghai',
            enabled: false,
            paramsJson: '{}',
            scriptContent: 'println "执行任务: ${task.title}"\n// return mcpClient.callTool(\'hunting-node\', \'hello-check\', [:])\nreturn [ok: true]'
        };
    },
    rowActions: function (row, ctx) {
        const label = row.title || ('#' + row.id);
        const post = async function (action, successText) {
            try {
                await apiJson(scheduledTaskEntity.resource + '/' + row.id + '/' + action, 'POST');
                toast(successText, 'success');
                ctx.refresh(false);
            } catch (error) {
                toast(errorText(error), 'error');
            }
        };
        const toggle = function () {
            ctx.modal.confirm({
                title: '切换启停状态',
                content: '确认切换任务「' + label + '」的启停状态？不会中断已经运行的脚本。',
                okText: '确认',
                onOk: function () { return post('toggle', '状态已更新'); }
            });
        };
        const run = function () {
            ctx.modal.confirm({
                title: '立即执行',
                content: '确认执行「' + label + '」的当前脚本？即使任务已停用也会执行一次。',
                okText: '执行',
                onOk: function () { return post('run', '已加入执行队列，请查看日志'); }
            });
        };
        const showLogs = function () {
            ctx.modal.info({
                title: '执行日志 - ' + label,
                width: 920,
                footer: null,
                content: <ScheduleLogs id={row.id} />
            });
        };
        return [
            <Button key="edit" type="link" size="small" onClick={function () { ctx.openEdit(row); }}>编辑</Button>,
            <Button key="toggle" type="link" size="small" onClick={toggle}>{row.enabled ? '停用' : '启用'}</Button>,
            <Button key="run" type="link" size="small" onClick={run}>立即执行</Button>,
            <Button key="logs" type="link" size="small" onClick={showLogs}>日志</Button>,
            <Button key="del" type="link" size="small" danger onClick={function () { ctx.remove(row); }}>删除</Button>
        ];
    }
};

export default scheduledTaskEntity;
