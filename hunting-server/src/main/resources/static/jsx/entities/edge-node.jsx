/** 边缘节点实体。 */
import { boolTag, textCell } from '../ui/renderers.jsx';

const edgeNodeEntity = {
    key: 'edge-nodes',
    title: '边缘节点',
    resource: '/admin/api/edge-nodes',
    dtUrl: '/admin/api/dt/edge-nodes',
    actionsWidth: 190,
    defaultSort: { field: 'nodeName', order: 'ascend' },
    label: function (row) {
        return row && row.nodeName ? row.nodeName : '该节点';
    },
    columns: [
        { title: '节点名称', dataIndex: 'nodeName', sorter: true },
        { title: '节点地址', dataIndex: 'nodeUrl', sorter: true, render: textCell },
        { title: '最后活跃时间', dataIndex: 'lastActiveTime', width: 180, sorter: true, render: textCell },
        {
            title: 'Token', dataIndex: 'hasToken', width: 100, sorter: true,
            render: function (value) { return boolTag(value, { true: '已配置', false: '未配置' }); }
        }
    ],
    filters: [
        { name: 'nodeName', label: '节点名称' },
        { name: 'nodeUrl', label: '节点地址' }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'nodeName', label: '节点名称', required: true },
            { name: 'nodeUrl', label: '节点地址', type: 'url', placeholder: 'http://' },
            { name: 'nodeToken', label: '节点 Token', type: 'password', placeholder: '新增可选；编辑留空不修改' },
            {
                name: 'lastActiveTime', label: '最后活跃时间',
                placeholder: '2026-12-09 18:30:00',
                help: '留空表示不记录；支持 yyyy-MM-dd HH:mm:ss'
            }
        ];
    }
};

export default edgeNodeEntity;
