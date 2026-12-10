import $ from 'jquery';
import { ajaxJson, handleError } from '../core/http.js';
import { toast } from '../core/ui.js';
import { reloadTable } from '../table/datatable.js';

/** 用户启用 / 停用按钮。 */
export function initUserToggle() {
    $(document).on('click', '.btn-user-toggle', function () {
        const $btn = $(this);
        const id = $btn.attr('data-id');
        const enabled = $btn.attr('data-enabled') === 'true';
        const action = enabled ? '停用' : '启用';
        if (!window.confirm('确认' + action + '该用户吗？')) {
            return;
        }
        ajaxJson('/admin/api/users/' + id + '/toggle', 'POST')
            .done(function () {
                toast(action + '成功');
                reloadTable($btn);
            })
            .fail(handleError);
    });
}
