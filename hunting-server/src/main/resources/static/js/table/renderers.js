import { escapeHtml } from '../core/html.js';
import { badgeClass } from '../core/ui.js';

/**
 * DataTables 列渲染器。
 * 通过 thead th 的 data-dt-render 选择，函数签名与 DataTables render 保持一致。
 */
export const renderers = {
    text: function (value) {
        return escapeHtml(value);
    },
    truncate: function (value, type, row, meta, opts) {
        if (value === null || value === undefined || value === '') {
            return '<span class="text-muted">-</span>';
        }
        const text = String(value);
        const short = text.length > opts.maxlen ? text.substring(0, opts.maxlen) + '…' : text;
        return '<span title="' + escapeHtml(text) + '">' + escapeHtml(short) + '</span>';
    },
    link: function (value) {
        if (!value) {
            return '<span class="text-muted">-</span>';
        }
        const href = String(value);
        const text = href.replace(/^https?:\/\//, '');
        return '<a href="' + escapeHtml(href) + '" target="_blank" rel="noopener">' + escapeHtml(text) + '</a>';
    },
    badge: function (value) {
        if (value === null || value === undefined || value === '') {
            return '<span class="text-muted">-</span>';
        }
        return '<span class="badge badge-status ' + badgeClass(value) + '">' + escapeHtml(value) + '</span>';
    },
    bool: function (value, type, row, meta, opts) {
        const key = String(value === true || value === 'true');
        const label = opts.map[key] || (value ? '是' : '否');
        return '<span class="badge badge-status ' + badgeClass(value) + '">' + escapeHtml(label) + '</span>';
    },
    avatar: function (value) {
        const name = value === null || value === undefined ? '' : String(value);
        const initial = name ? name.substring(0, 1).toUpperCase() : '?';
        return '<div class="d-flex align-items-center gap-2">'
            + '<span class="user-avatar sm">' + escapeHtml(initial) + '</span>'
            + '<span class="fw-semibold">' + escapeHtml(name) + '</span>'
            + '</div>';
    },
    progress: function (value, type, row, meta, opts) {
        if (!row) {
            return '<span class="text-muted">-</span>';
        }
        const done = Number(row[opts.valueField] || 0);
        const total = Number(row[opts.totalField] || 0);
        const percent = total > 0 ? Math.min(100, Math.round(done * 100 / total)) : 0;
        return '<div class="dt-progress" title="' + done + ' / ' + total + '">'
            + '<div class="dt-progress-bar" style="width:' + percent + '%"></div>'
            + '</div>'
            + '<span class="small text-muted">' + done + ' / ' + total + '</span>';
    },
    resume: function (value) {
        return Number(value || 0) > 0
            ? '<span class="badge badge-status badge-SUCCESS">已抓取</span>'
            : '<span class="badge badge-status badge-CANCELLED">无</span>';
    },
    'user-toggle': function (value, type, row) {
        const enabled = row.enabled === true || row.enabled === 'true';
        return '<button type="button" class="btn btn-sm btn-outline-secondary btn-user-toggle"'
            + ' data-id="' + escapeHtml(row.id) + '" data-enabled="' + enabled + '">'
            + (enabled ? '停用' : '启用')
            + '</button>';
    },
    actions: function (value, type, row, meta, opts) {
        if (!row || row.id === null || row.id === undefined) {
            return '';
        }
        const id = escapeHtml(row.id);
        let html = '<div class="btn-group btn-group-sm" role="group">'
            + '<button type="button" class="btn btn-outline-primary" data-crud-edit data-id="' + id + '">编辑</button>'
            + '<button type="button" class="btn btn-outline-danger" data-crud-delete data-id="' + id + '">删除</button>';
        if (opts.resource === '/admin/api/users') {
            const enabled = row.enabled === true || row.enabled === 'true';
            html += '<button type="button" class="btn btn-outline-secondary btn-user-toggle"'
                + ' data-id="' + id + '" data-enabled="' + enabled + '">'
                + (enabled ? '停用' : '启用') + '</button>';
        }
        if (opts.resource === '/admin/api/scheduled-tasks') {
            html += '<button type="button" class="btn btn-outline-secondary" data-schedule-action="toggle" data-id="' + id + '">'
                + (row.enabled ? '停用' : '启用') + '</button>'
                + '<button type="button" class="btn btn-outline-success" data-schedule-action="run" data-id="' + id + '">执行</button>'
                + '<button type="button" class="btn btn-outline-info" data-schedule-action="logs" data-id="' + id + '">日志</button>';
        }
        if (opts.resource === '/admin/api/groovy-scripts') {
            html += '<button type="button" class="btn btn-outline-info"'
                + ' data-groovy-script-content data-id="' + id + '">编辑脚本</button>';
        }
        return html + '</div>';
    }
};
