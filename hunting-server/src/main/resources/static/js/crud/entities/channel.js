/** 渠道实体：新增 / 编辑表单配置。 */
export const channelEntity = {
    title: '渠道',
    label: function (row) {
        return row && row.channelName ? row.channelName : '该渠道';
    },
    fields: function (done) {
        done([
            { name: 'id', type: 'hidden' },
            { name: 'channelName', label: '渠道名称', required: true },
            { name: 'channelUrl', label: '渠道地址', type: 'url', placeholder: 'https://' },
            { name: 'loginType', label: '登录方式', placeholder: 'PASSWORD / QR_CODE' },
            { name: 'weight', label: '权重', type: 'number', min: 0, value: 5 },
            { name: 'channelDesc', label: '描述', type: 'textarea', col: 12, rows: 2 }
        ]);
    },
    defaults: function () {
        return { weight: 5 };
    }
};
