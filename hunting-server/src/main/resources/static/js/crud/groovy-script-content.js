import $ from 'jquery';
import { ajaxJson, handleError } from '../core/http.js';
import { toast } from '../core/ui.js';
import { adminModal } from './modal.js';
import { reloadCardTable } from '../table/datatable.js';

/** 列表操作列“编辑脚本”按钮：单独加载 / 保存 Groovy 脚本正文。 */
function openScriptContent(element) {
    const id = $(element).attr('data-id');
    if (!id) {
        return;
    }
    const $table = $(element).closest('table[data-dt]');
    const resource = $table.attr('data-crud-resource') || '/admin/api/groovy-scripts';
    const api = $table.data('dtApi');
    const row = api ? api.row($(element).closest('tr')).data() : null;
    const label = row && row.title ? row.title : '#' + id;
    const path = resource + '/' + id + '/content';

    ajaxJson(path, 'GET').done(function (detail) {
        adminModal.open({
            title: '编辑脚本内容 - ' + label,
            size: 'xl',
            submitText: '保存脚本',
            fields: [{
                name: 'scriptContent',
                label: '脚本内容（Groovy）',
                type: 'code',
                col: 12,
                rows: 22,
                required: true,
                help: 'Tab 缩进 4 空格；Shift+Tab 反缩进；Ctrl+/ 切换行注释；Ctrl+S 提交保存'
            }],
            data: detail || {},
            onError: handleError,
            onSuccess: function () {
                toast('脚本内容已保存', 'success');
                reloadCardTable(element, false);
            },
            onSubmit: function (values) {
                return ajaxJson(path, 'PUT', { scriptContent: values.scriptContent });
            }
        });
    }).fail(handleError);
}

export function initGroovyScriptContent() {
    $(document).on('click', '[data-groovy-script-content]', function () {
        openScriptContent(this);
    });
}
