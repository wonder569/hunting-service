import $ from 'jquery';
import { url } from '../../core/context.js';
import { handleError } from '../../core/http.js';

/** 账号实体：表单里的渠道 / 节点下拉需要异步加载。 */
export const accountEntity = {
    title: '账号',
    label: function (row) {
        return row && row.accountNumber ? row.accountNumber : '该账号';
    },
    fields: function (done) {
        $.when(
            $.getJSON(url('/admin/api/channels/options')),
            $.getJSON(url('/admin/api/edge-nodes/options'))
        ).done(function (channels, nodes) {
            done([
                { name: 'id', type: 'hidden' },
                { name: 'accountNumber', label: '账号', required: true },
                { name: 'accountPassword', label: '账号密码', type: 'password', placeholder: '新增必填；编辑留空不修改' },
                { name: 'accountUsername', label: '持有人' },
                { name: 'chatProps', label: '聊天道具', type: 'number', min: 0, value: 0 },
                { name: 'relateChannel', label: '关联渠道', type: 'select', options: channels[0] || [] },
                { name: 'relateEdgeNode', label: '关联节点', type: 'select', options: nodes[0] || [] },
                { name: 'accountDesc', label: '描述', type: 'textarea', col: 12, rows: 2 }
            ]);
        }).fail(handleError);
    },
    defaults: function () {
        return { chatProps: 0 };
    }
};
