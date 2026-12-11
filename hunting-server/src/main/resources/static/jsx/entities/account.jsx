/** 账号实体：渠道 / 节点下拉选项异步加载。 */
import { textCell, truncateCell } from '../ui/renderers.jsx';
import { apiJson, errorText } from '../core/http.js';
import { toast } from '../ui/message.js';

const accountEntity = {
    key: 'accounts',
    title: '账号',
    resource: '/admin/api/accounts',
    dtUrl: '/admin/api/dt/accounts',
    actionsWidth: 190,
    defaultSort: { field: 'accountNumber', order: 'ascend' },
    label: function (row) {
        return row && row.accountNumber ? row.accountNumber : '该账号';
    },
    columns: [
        { title: '账号', dataIndex: 'accountNumber', sorter: true },
        { title: '持有人', dataIndex: 'accountUsername', render: textCell },
        { title: '关联渠道', dataIndex: 'relateChannelName', sorter: false, render: textCell },
        { title: '关联节点', dataIndex: 'relateEdgeNodeName', sorter: false, render: textCell },
        { title: '聊天道具', dataIndex: 'chatProps', width: 90, sorter: true, render: textCell },
        {
            title: '描述', dataIndex: 'accountDesc', sorter: true,
            render: function (v) { return truncateCell(v, 36); }
        }
    ],
    filters: [
        { name: 'accountNumber', label: '账号' },
        { name: 'accountUsername', label: '持有人' },
        { name: 'accountDesc', label: '描述' },
        { name: 'chatProps', label: '聊天道具', type: 'number' }
    ],
    loadOptions: async function () {
        const results = await Promise.allSettled([
            apiJson('/admin/api/channels/options'),
            apiJson('/admin/api/edge-nodes/options')
        ]);
        const options = {};
        if (results[0].status === 'fulfilled') {
            options.relateChannel = results[0].value || [];
        } else {
            toast(errorText(results[0].reason), 'error');
        }
        if (results[1].status === 'fulfilled') {
            options.relateEdgeNode = results[1].value || [];
        } else {
            toast(errorText(results[1].reason), 'error');
        }
        return options;
    },
    fields: function (options) {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'accountNumber', label: '账号', required: true },
            { name: 'accountPassword', label: '账号密码', type: 'password', placeholder: '新增必填；编辑留空不修改' },
            { name: 'accountUsername', label: '持有人' },
            { name: 'chatProps', label: '聊天道具', type: 'number', min: 0, value: 0 },
            { name: 'relateChannel', label: '关联渠道', type: 'select', options: options.relateChannel || [] },
            { name: 'relateEdgeNode', label: '关联节点', type: 'select', options: options.relateEdgeNode || [] },
            { name: 'accountDesc', label: '描述', type: 'textarea', col: 12, rows: 2 }
        ];
    },
    defaults: function () {
        return { chatProps: 0 };
    }
};

export default accountEntity;
