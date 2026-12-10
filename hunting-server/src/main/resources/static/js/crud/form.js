import $ from 'jquery';
import { ajaxJson, handleError } from '../core/http.js';
import { toast } from '../core/ui.js';
import { adminModal } from './modal.js';
import { CRUD } from './entities/index.js';
import { reloadCardTable } from '../table/datatable.js';

function crudContext(element) {
    const $element = $(element);
    let $table = $element.closest('.page-card').find('table[data-dt]').first();
    if (!$table.length && $element.is('table[data-dt]')) {
        $table = $element;
    }
    const resource = $table.attr('data-crud-resource') || $element.attr('data-crud-resource');
    return { resource: resource, table: $table, api: $table.data('dtApi'), config: CRUD[resource] };
}

function openCrudForm(element, id) {
    const context = crudContext(element);
    if (!context.resource || !context.config) {
        toast('当前页面未配置新增/编辑表单', 'danger');
        return;
    }
    context.config.fields(function (fields) {
        const load = id ? ajaxJson(context.resource + '/' + id, 'GET') : $.Deferred().resolve({}).promise();
        load.done(function (detail) {
            const initial = $.extend({}, context.config.defaults ? context.config.defaults() : {}, detail || {});
            adminModal.open({
                title: (id ? '编辑' : '新增') + context.config.title,
                size: 'lg',
                submitText: id ? '保存' : '创建',
                fields: fields,
                data: initial,
                onError: handleError,
                onSuccess: function () {
                    toast((id ? '保存' : '新增') + context.config.title + '成功', 'success');
                    reloadCardTable(context.table[0] || element, true);
                },
                onSubmit: function (payload) {
                    const body = $.extend({}, payload);
                    delete body.id;
                    return ajaxJson(id ? context.resource + '/' + id : context.resource,
                        id ? 'PUT' : 'POST', body);
                }
            });
        }).fail(handleError);
    });
}

function deleteCrudRecord(element, id) {
    const context = crudContext(element);
    if (!context.resource || !context.config) {
        toast('当前页面未配置删除操作', 'danger');
        return;
    }
    const row = context.api ? context.api.row($(element).closest('tr')).data() : null;
    const label = context.config.label ? context.config.label(row || {}) : '该记录';
    adminModal.confirm({
        title: '删除确认',
        message: '确认删除「' + label + '」吗？删除后不可恢复。',
        confirmText: '确认删除',
        danger: true,
        onError: handleError,
        onSuccess: function () {
            toast('删除' + context.config.title + '成功', 'success');
            reloadCardTable(context.table[0] || element, false);
        },
        onConfirm: function () {
            return ajaxJson(context.resource + '/' + id, 'DELETE');
        }
    });
}

/** 绑定列表页的新增 / 编辑 / 删除按钮。 */
export function initCrudActions() {
    $(document).on('click', '[data-crud-add]', function () {
        openCrudForm(this, null);
    });

    $(document).on('click', '[data-crud-edit]', function () {
        openCrudForm(this, $(this).attr('data-id'));
    });

    $(document).on('click', '[data-crud-delete]', function () {
        deleteCrudRecord(this, $(this).attr('data-id'));
    });
}
