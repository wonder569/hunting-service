/** 用户实体：新增 / 编辑表单配置。 */
export const userEntity = {
    title: '用户',
    label: function (row) {
        return row && row.username ? row.username : '该用户';
    },
    fields: function (done) {
        done([
            { name: 'id', type: 'hidden' },
            { name: 'username', label: '用户名', required: true, placeholder: '登录用户名' },
            { name: 'password', label: '密码', type: 'password', placeholder: '新增必填；编辑留空不修改' },
            { name: 'email', label: '邮箱', type: 'email' },
            { name: 'phone', label: '手机号' },
            { name: 'enabled', label: '启用账号', type: 'checkbox', value: true }
        ]);
    },
    defaults: function () {
        return { enabled: true };
    }
};
