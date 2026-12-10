/** 边缘节点实体：新增 / 编辑表单配置。 */
export const edgeNodeEntity = {
    title: '边缘节点',
    label: function (row) {
        return row && row.nodeName ? row.nodeName : '该节点';
    },
    fields: function (done) {
        done([
            { name: 'id', type: 'hidden' },
            { name: 'nodeName', label: '节点名称', required: true },
            { name: 'nodeUrl', label: '节点地址', type: 'url', placeholder: 'http://' },
            { name: 'nodeToken', label: '节点 Token', type: 'password', placeholder: '新增可选；编辑留空不修改' },
            { name: 'lastActiveTime', label: '最后活跃时间', placeholder: '2026-12-09 18:30:00', help: '留空表示不记录；支持 yyyy-MM-dd HH:mm:ss' }
        ]);
    }
};
