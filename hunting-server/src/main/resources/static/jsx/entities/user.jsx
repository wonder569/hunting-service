/** 用户实体：启用/停用走行内独立操作。 */
import { avatarCell, boolTag } from '../ui/renderers.jsx';
import { apiJson, errorText } from '../core/http.js';
import { toast } from '../ui/message.js';
import { Button } from 'antd';

const userEntity = {
    key: 'users',
    title: '用户',
    resource: '/admin/api/users',
    dtUrl: '/admin/api/dt/users',
    actionsWidth: 230,
    defaultSort: { field: 'username', order: 'ascend' },
    label: function (row) {
        return row && row.username ? row.username : '该用户';
    },
    columns: [
        { title: '用户名', dataIndex: 'username', sorter: true, render: avatarCell },
        { title: '邮箱', dataIndex: 'email' },
        { title: '手机号', dataIndex: 'phone' },
        {
            title: '状态', dataIndex: 'enabled', width: 90, sorter: true,
            render: function (value) { return boolTag(value, { true: '启用', false: '停用' }); }
        }
    ],
    filters: [
        { name: 'username', label: '用户名' },
        { name: 'email', label: '邮箱' },
        { name: 'phone', label: '手机号' },
        {
            name: 'enabled', label: '状态', type: 'select',
            options: [{ value: 'true', label: '启用' }, { value: 'false', label: '停用' }]
        }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'username', label: '用户名', required: true, placeholder: '登录用户名' },
            { name: 'password', label: '密码', type: 'password', placeholder: '新增必填；编辑留空不修改' },
            { name: 'email', label: '邮箱', type: 'email' },
            { name: 'phone', label: '手机号' },
            { name: 'enabled', label: '启用账号', type: 'checkbox', value: true }
        ];
    },
    defaults: function () {
        return { enabled: true };
    },
    /** 行内启用 / 停用。 */
    rowActions: function (row, ctx) {
        const enabled = row.enabled === true || row.enabled === 'true';
        const action = enabled ? '停用' : '启用';
        const toggle = function () {
            ctx.modal.confirm({
                title: action + '确认',
                content: '确认' + action + '用户「' + (row.username || '#' + row.id) + '」吗？',
                okText: action,
                onOk: async function () {
                    try {
                        await apiJson(userEntity.resource + '/' + row.id + '/toggle', 'POST');
                        toast(action + '成功', 'success');
                        ctx.refresh(true);
                    } catch (error) {
                        toast(errorText(error), 'error');
                    }
                }
            });
        };
        return [
            <Button key="edit" type="link" size="small" onClick={function () { ctx.openEdit(row); }}>编辑</Button>,
            <Button key="toggle" type="link" size="small" onClick={toggle}>{action}</Button>,
            <Button key="del" type="link" size="small" danger onClick={function () { ctx.remove(row); }}>删除</Button>
        ];
    }
};

export default userEntity;
