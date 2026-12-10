import $ from 'jquery';
import { url } from '../core/context.js';
import { escapeHtml } from '../core/html.js';
import { handleError } from '../core/http.js';
import { buildColumn, parseOrder, LANGUAGE } from './columns.js';

/**
 * 将 DataTables 的工具栏与分页移出滚动区域。
 * 卡片头部、工具栏、分页固定，只有表格区域随可用高度伸缩。
 */
function arrangeTableLayout($table) {
    const $card = $table.closest('.page-card.table-card');
    const $wrap = $table.closest('.table-wrap');
    const $container = $table.closest('.dt-container');
    if (!$card.length || !$wrap.length || !$container.length) {
        return;
    }

    $card.addClass('table-card-adaptive');
    // Bootstrap5 集成会替换 DataTables 默认行类名，按实际功能块识别而非固定 class
    $container.children().each(function () {
        const $row = $(this);
        if ($row.find('.dt-length, .dt-search').length) {
            $row.removeClass('mt-2').addClass('dt-bar-top').insertBefore($wrap);
        } else if ($row.find('.dt-info, .dt-paging').length) {
            $row.removeClass('mt-2').addClass('dt-bar-bottom').insertAfter($wrap);
        }
    });
}

function initTable(table) {
    const $table = $(table);
    if ($table.attr('data-dt-ready') === '1') {
        return;
    }
    if (!$.fn.DataTable) {
        $table.after('<div class="text-danger small mt-2">DataTables 未加载，请检查 /DataTables-3.1.6/js 静态资源。</div>');
        return;
    }
    const crudResource = $table.attr('data-crud-resource');
    let actionsAdded = false;
    if (crudResource && $table.find('thead th[data-dt-render="actions"]').length === 0) {
        // 计算列：data 设为 null，由 renderer 用整行数据生成操作按钮。
        // 注意属性必须避开 DataTables 内置列选项名（data-render 会被它当成 columns.render）。
        $table.find('thead tr').prepend('<th class="col-actions" data-dt-render="actions"'
            + ' data-orderable="false" data-searchable="false"'
            + ' data-resource="' + escapeHtml(crudResource) + '" data-width="190px">操作</th>');
        actionsAdded = true;
    }
    const columns = [];
    $table.find('thead th').each(function () {
        columns.push(buildColumn($(this)));
    });
    const order = parseOrder($table.attr('data-dt-order'));
    if (actionsAdded) {
        // 操作列插到最左侧，原 data-dt-order 索引整体右移一位
        order.forEach(function (item) {
            item[0] += 1;
        });
    }
    const api = $table.DataTable({
        serverSide: true,
        processing: true,
        autoWidth: false,
        searchDelay: 400,
        pageLength: 10,
        lengthMenu: [10, 25, 50, 100],
        order: order,
        ajax: {
            url: url($table.attr('data-dt-url')),
            type: 'GET',
            dataSrc: 'data',
            data: function (params) {
                $table.closest('.page-card').find('form[data-filter-form] [data-filter-field]')
                    .each(function () {
                        const value = String($(this).val() || '').trim();
                        if (value !== '') {
                            params['filters[' + $(this).attr('data-filter-field') + ']'] = value;
                        }
                    });
            },
            error: handleError
        },
        columns: columns,
        layout: {
            topStart: 'pageLength',
            topEnd: 'search',
            bottomStart: 'info',
            bottomEnd: 'paging'
        },
        language: LANGUAGE
    });
    arrangeTableLayout($table);
    $table.attr('data-dt-ready', '1').data('dtApi', api);
}

/** 初始化页面上所有 table[data-dt]。 */
export function initTables() {
    $('table[data-dt]').each(function () {
        initTable(this);
    });
}

/** 刷新元素所在的表格。 */
export function reloadTable(element, resetPaging) {
    const table = $(element).closest('table[data-dt]')[0];
    if (!table) {
        return;
    }
    const api = $(table).data('dtApi');
    if (api) {
        api.ajax.reload(null, resetPaging === true);
    }
}

/** 刷新元素所在卡片内的表格。 */
export function reloadCardTable(element, resetPaging) {
    const api = $(element).closest('.page-card').find('table[data-dt]').data('dtApi');
    if (api) {
        api.ajax.reload(null, resetPaging === true);
    }
}

/** 绑定筛选表单的查询 / 重置。 */
export function initFilterForms() {
    $(document).on('submit', 'form[data-filter-form]', function (event) {
        event.preventDefault();
        reloadCardTable(this, true);
    });

    $(document).on('click', '[data-filter-reset]', function () {
        $(this).closest('form')[0].reset();
        reloadCardTable(this, true);
    });
}
