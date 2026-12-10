/** Groovy 脚本基础信息表单配置；脚本正文通过列表操作列的独立按钮编辑。 */
export const groovyScriptEntity = {
    title: 'Groovy 脚本',
    label: function (row) {
        return row && row.title ? row.title : '该脚本';
    },
    fields: function (done) {
        done([
            { name: 'id', type: 'hidden' },
            { name: 'title', label: '脚本标题', required: true },
            { name: 'description', label: '描述', type: 'textarea', col: 12, rows: 2 },
            { name: 'version', label: '版本号', value: '1.0', placeholder: '1.0' },
            {
                name: 'activated', label: '是否激活', type: 'select', value: 'Y',
                options: [{ value: 'Y', label: '是' }, { value: 'N', label: '否' }]
            }
        ]);
    },
    defaults: function () {
        return { version: '1.0', activated: 'Y' };
    }
};
