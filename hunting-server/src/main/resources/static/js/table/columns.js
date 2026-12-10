import { escapeHtml } from '../core/html.js';
import { renderers } from './renderers.js';

/** 依据 thead th 的 data-* 属性生成 DataTables 列配置。 */
export function buildColumn($th) {
    const field = $th.attr('data-field') || null;
    const render = $th.attr('data-dt-render') || 'text';
    let map = {};
    try {
        map = JSON.parse($th.attr('data-map') || '{}');
    } catch (e) {
        map = {};
    }
    const opts = {
        maxlen: parseInt($th.attr('data-maxlen'), 10) || 60,
        map: map,
        valueField: $th.attr('data-value-field'),
        totalField: $th.attr('data-total-field'),
        resource: $th.attr('data-resource')
    };
    const column = {
        data: field,
        defaultContent: '',
        orderable: $th.attr('data-orderable') !== 'false',
        searchable: $th.attr('data-searchable') !== 'false'
    };
    const className = $th.attr('class');
    if (className) {
        column.className = className;
    }
    const width = $th.attr('data-width');
    if (width) {
        column.width = width;
    }
    column.render = function (value, type, row) {
        if (type !== 'display') {
            // 计算列（data: null）在非 display 场景下拿到的是整行对象，不能回传
            return value === null || value === undefined || typeof value === 'object'
                ? ''
                : value;
        }
        const fn = renderers[render] || renderers.text;
        try {
            return fn(value, type, row, null, opts);
        } catch (e) {
            return escapeHtml(value);
        }
    };
    return column;
}

/** 解析 data-dt-order="列索引,asc|desc"。 */
export function parseOrder(raw) {
    if (!raw) {
        return [];
    }
    const parts = String(raw).split(',');
    const index = parseInt(parts[0], 10);
    if (isNaN(index)) {
        return [];
    }
    return [[index, parts[1] === 'asc' ? 'asc' : 'desc']];
}

/** DataTables 中文语言包。 */
export const LANGUAGE = {
    search: '',
    searchPlaceholder: '搜索全部字段',
    lengthMenu: '每页 _MENU_ 条',
    info: '第 _START_ - _END_ 条 / 共 _TOTAL_ 条',
    infoEmpty: '暂无数据',
    infoFiltered: '（从 _MAX_ 条中过滤）',
    zeroRecords: '没有匹配的记录',
    emptyTable: '暂无数据',
    processing: '加载中…',
    paginate: { first: '首页', previous: '上一页', next: '下一页', last: '末页' }
};
