/**
 * 中后台前端脚本（jQuery + jQuery DataTables 3.x）。
 *
 * 1. 导航：a[data-partial] 走 X-Partial 请求，替换 #page-content，实现局部刷新。
 * 2. 列表：table[data-dt] 自动按 thead th 的 data-* 配置初始化服务端模式 DataTables。
 *    列配置示例：
 *      <th data-field="username" data-render="avatar">用户名</th>
 *      <th data-field="enabled" data-render="bool" data-map='{"true":"启用","false":"停用"}'>状态</th>
 *      <th data-field="foundCount" data-render="progress"
 *          data-value-field="foundCount" data-total-field="targetCount">进度</th>
 *    支持的 data-render：text / truncate / link / badge / bool / avatar / progress / resume / user-toggle
 *    其他可选：data-width / data-orderable / data-searchable / data-maxlen
 */
(function ($) {
    'use strict';

    var CTX = (window.__CTX__ || '/').replace(/\/$/, '');

    function url(path) {
        return CTX + path;
    }

    function escapeHtml(value) {
        if (value === null || value === undefined) {
            return '';
        }
        return String(value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function csrfHeaders() {
        var token = $('meta[name="_csrf"]').attr('content');
        var header = $('meta[name="_csrf_header"]').attr('content');
        var headers = {};
        if (token && header) {
            headers[header] = token;
        }
        return headers;
    }

    function ajaxJson(path, method, data) {
        var options = {
            url: url(path),
            method: method,
            contentType: 'application/json; charset=UTF-8',
            headers: csrfHeaders()
        };
        if (data !== undefined) {
            options.data = JSON.stringify(data);
        }
        return $.ajax(options);
    }

    function toast(message, type) {
        var colors = { success: '#67c23a', danger: '#f56c6c', warning: '#e6a23c', info: '#909399' };
        var $container = $('#toast-container');
        if (!$container.length) {
            $container = $('<div id="toast-container" class="toast-container"></div>').appendTo('body');
        }
        var $item = $('<div class="admin-toast"></div>')
            .text(message)
            .css('background', colors[type] || colors.info);
        $container.append($item);
        setTimeout(function () {
            $item.fadeOut(200, function () {
                $item.remove();
            });
        }, 2200);
    }

    /* ---------------- 全局登录态拦截 ---------------- */

    var redirecting = false;

    function isLoginPage() {
        return location.pathname === url('/login');
    }

    /** 401，或服务端 302 后最终落到登录页（兼容未配置 EntryPoint 的旧行为）。 */
    function isUnauthorized(xhr) {
        if (!xhr) {
            return false;
        }
        if (xhr.status === 401) {
            return true;
        }
        var finalUrl = xhr.responseURL || '';
        return xhr.status === 200 && /\/login(\?|#|$)/.test(finalUrl);
    }

    /** 整页跳登录，带上当前地址以便登录后回跳。 */
    function redirectToLogin() {
        if (redirecting || isLoginPage()) {
            return;
        }
        redirecting = true;
        var back = location.pathname + location.search + location.hash;
        location.replace(url('/login') + '?redirect=' + encodeURIComponent(back));
    }

    // 兜底：任何 jQuery 请求（含 DataTables、局部刷新、CSRF AJAX）401 都整页重定向
    $(document).ajaxError(function (event, xhr) {
        if (isUnauthorized(xhr)) {
            redirectToLogin();
        }
    });

    function handleError(xhr) {
        if (isUnauthorized(xhr)) {
            redirectToLogin();
            return;
        }
        var message = '操作失败 (' + (xhr.status || 0) + ')';
        if (xhr.responseJSON && xhr.responseJSON.message) {
            message = xhr.responseJSON.message;
        } else if (xhr.status === 403) {
            message = '没有权限或会话已失效，请刷新页面重试';
        }
        toast(message, 'danger');
    }

    function badgeClass(value) {
        if (value === true) {
            return 'badge-SUCCESS';
        }
        if (value === false) {
            return 'badge-CANCELLED';
        }
        var s = String(value || '').toUpperCase();
        if (/PENDING|WAIT|DRAFT/.test(s)) {
            return 'badge-PENDING';
        }
        if (/SUCCESS|COMPLETED|NORMAL|ACTIVE|PUBLISHED|RUNNING/.test(s)) {
            return 'badge-SUCCESS';
        }
        if (/FAIL|ERROR|EXCEPTION|REJECT/.test(s)) {
            return 'badge-FAILED';
        }
        if (/CANCEL|PAUSE|STOP|DISABLE|未回复/.test(s)) {
            return 'badge-CANCELLED';
        }
        return 'badge-RUNNING';
    }

    /* ---------------- 渲染器 ---------------- */

    var renderers = {
        text: function (value) {
            return escapeHtml(value);
        },
        truncate: function (value, type, row, meta, opts) {
            if (value === null || value === undefined || value === '') {
                return '<span class="text-muted">-</span>';
            }
            var text = String(value);
            var short = text.length > opts.maxlen ? text.substring(0, opts.maxlen) + '…' : text;
            return '<span title="' + escapeHtml(text) + '">' + escapeHtml(short) + '</span>';
        },
        link: function (value) {
            if (!value) {
                return '<span class="text-muted">-</span>';
            }
            var href = String(value);
            var text = href.replace(/^https?:\/\//, '');
            return '<a href="' + escapeHtml(href) + '" target="_blank" rel="noopener">' + escapeHtml(text) + '</a>';
        },
        badge: function (value) {
            if (value === null || value === undefined || value === '') {
                return '<span class="text-muted">-</span>';
            }
            return '<span class="badge badge-status ' + badgeClass(value) + '">' + escapeHtml(value) + '</span>';
        },
        bool: function (value, type, row, meta, opts) {
            var key = String(value === true || value === 'true');
            var label = opts.map[key] || (value ? '是' : '否');
            return '<span class="badge badge-status ' + badgeClass(value) + '">' + escapeHtml(label) + '</span>';
        },
        avatar: function (value) {
            var name = value === null || value === undefined ? '' : String(value);
            var initial = name ? name.substring(0, 1).toUpperCase() : '?';
            return '<div class="d-flex align-items-center gap-2">'
                + '<span class="user-avatar sm">' + escapeHtml(initial) + '</span>'
                + '<span class="fw-semibold">' + escapeHtml(name) + '</span>'
                + '</div>';
        },
        progress: function (value, type, row, meta, opts) {
            if (!row) {
                return '<span class="text-muted">-</span>';
            }
            var done = Number(row[opts.valueField] || 0);
            var total = Number(row[opts.totalField] || 0);
            var percent = total > 0 ? Math.min(100, Math.round(done * 100 / total)) : 0;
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
            var enabled = row.enabled === true || row.enabled === 'true';
            return '<button type="button" class="btn btn-sm btn-outline-secondary btn-user-toggle"'
                + ' data-id="' + escapeHtml(row.id) + '" data-enabled="' + enabled + '">'
                + (enabled ? '停用' : '启用')
                + '</button>';
        },
        actions: function (value, type, row, meta, opts) {
            if (!row || row.id === null || row.id === undefined) {
                return '';
            }
            var id = escapeHtml(row.id);
            var html = '<div class="btn-group btn-group-sm" role="group">'
                + '<button type="button" class="btn btn-outline-primary" data-crud-edit data-id="' + id + '">编辑</button>'
                + '<button type="button" class="btn btn-outline-danger" data-crud-delete data-id="' + id + '">删除</button>';
            if (opts.resource === '/admin/api/users') {
                var enabled = row.enabled === true || row.enabled === 'true';
                html += '<button type="button" class="btn btn-outline-secondary btn-user-toggle"'
                    + ' data-id="' + id + '" data-enabled="' + enabled + '">'
                    + (enabled ? '停用' : '启用') + '</button>';
            }
            return html + '</div>';
        }
    };

    function buildColumn($th) {
        var field = $th.attr('data-field');
        var render = $th.attr('data-render') || 'text';
        var map = {};
        try {
            map = JSON.parse($th.attr('data-map') || '{}');
        } catch (e) {
            map = {};
        }
        var opts = {
            maxlen: parseInt($th.attr('data-maxlen'), 10) || 60,
            map: map,
            valueField: $th.attr('data-value-field'),
            totalField: $th.attr('data-total-field'),
            resource: $th.attr('data-resource')
        };
        var column = {
            data: field,
            defaultContent: '',
            orderable: $th.attr('data-orderable') !== 'false',
            searchable: $th.attr('data-searchable') !== 'false'
        };
        var width = $th.attr('data-width');
        if (width) {
            column.width = width;
        }
        column.render = function (value, type, row) {
            if (type !== 'display') {
                return value === null || value === undefined ? '' : value;
            }
            var fn = renderers[render] || renderers.text;
            try {
                return fn(value, type, row, null, opts);
            } catch (e) {
                return escapeHtml(value);
            }
        };
        return column;
    }

    function parseOrder(raw) {
        if (!raw) {
            return [];
        }
        var parts = String(raw).split(',');
        var index = parseInt(parts[0], 10);
        if (isNaN(index)) {
            return [];
        }
        return [[index, parts[1] === 'asc' ? 'asc' : 'desc']];
    }

    var LANGUAGE = {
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

    function initTable(table) {
        var $table = $(table);
        if ($table.attr('data-dt-ready') === '1') {
            return;
        }
        if (!$.fn.DataTable) {
            $table.after('<div class="text-danger small mt-2">DataTables 未加载，请检查 /DataTables-3.1.6/js 静态资源。</div>');
            return;
        }
        var crudResource = $table.attr('data-crud-resource');
        if (crudResource && $table.find('thead th[data-render="actions"]').length === 0) {
            $table.find('thead tr').append('<th data-field="__actions" data-render="actions"'
                + ' data-orderable="false" data-searchable="false"'
                + ' data-resource="' + escapeHtml(crudResource) + '" data-width="190px">操作</th>');
        }
        var columns = [];
        $table.find('thead th').each(function () {
            columns.push(buildColumn($(this)));
        });
        var api = $table.DataTable({
            serverSide: true,
            processing: true,
            autoWidth: false,
            searchDelay: 400,
            pageLength: 10,
            lengthMenu: [10, 25, 50, 100],
            order: parseOrder($table.attr('data-dt-order')),
            ajax: {
                url: url($table.attr('data-dt-url')),
                type: 'GET',
                dataSrc: 'data',
                data: function (params) {
                    $table.closest('.page-card').find('form[data-filter-form] [data-filter-field]')
                        .each(function () {
                            var value = $.trim($(this).val() || '');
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
        $table.attr('data-dt-ready', '1').data('dtApi', api);
    }

    function initTables() {
        $('table[data-dt]').each(function () {
            initTable(this);
        });
    }

    function reloadTable(element, resetPaging) {
        var table = $(element).closest('table[data-dt]')[0];
        if (!table) {
            return;
        }
        var api = $(table).data('dtApi');
        if (api) {
            api.ajax.reload(null, resetPaging === true);
        }
    }

    /* ---------------- 表单查询 ---------------- */

    function reloadCardTable(element, resetPaging) {
        var api = $(element).closest('.page-card').find('table[data-dt]').data('dtApi');
        if (api) {
            api.ajax.reload(null, resetPaging === true);
        }
    }

    $(document).on('submit', 'form[data-filter-form]', function (event) {
        event.preventDefault();
        reloadCardTable(this, true);
    });

    $(document).on('click', '[data-filter-reset]', function () {
        $(this).closest('form')[0].reset();
        reloadCardTable(this, true);
    });

    /* ---------------- 新增 / 编辑 / 删除 ---------------- */

    var CRUD = {
        '/admin/api/users': {
            title: '用户',
            label: function (row) { return row && row.username ? row.username : '该用户'; },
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
            defaults: function () { return { enabled: true }; }
        },
        '/admin/api/accounts': {
            title: '账号',
            label: function (row) { return row && row.accountNumber ? row.accountNumber : '该账号'; },
            fields: function (done) {
                $.when(
                    $.getJSON(url('/admin/api/channels/options')),
                    $.getJSON(url('/admin/api/edge-nodes/options'))
                ).done(function (channels, nodes) {
                    done([
                        { name: 'id', type: 'hidden' },
                        { name: 'accountNumber', label: '账号', required: true },
                        { name: 'accountPassword', label: '账号密码', type: 'password', placeholder: '新增必填；编辑留空不修改' },
                        { name: 'accountUsername', label: '持有人' },
                        { name: 'chatProps', label: '聊天道具', type: 'number', min: 0, value: 0 },
                        { name: 'relateChannel', label: '关联渠道', type: 'select', options: channels[0] || [] },
                        { name: 'relateEdgeNode', label: '关联节点', type: 'select', options: nodes[0] || [] },
                        { name: 'accountDesc', label: '描述', type: 'textarea', col: 12, rows: 2 }
                    ]);
                }).fail(handleError);
            },
            defaults: function () { return { chatProps: 0 }; }
        },
        '/admin/api/channels': {
            title: '渠道',
            label: function (row) { return row && row.channelName ? row.channelName : '该渠道'; },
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
            defaults: function () { return { weight: 5 }; }
        },
        '/admin/api/edge-nodes': {
            title: '边缘节点',
            label: function (row) { return row && row.nodeName ? row.nodeName : '该节点'; },
            fields: function (done) {
                done([
                    { name: 'id', type: 'hidden' },
                    { name: 'nodeName', label: '节点名称', required: true },
                    { name: 'nodeUrl', label: '节点地址', type: 'url', placeholder: 'http://' },
                    { name: 'nodeToken', label: '节点 Token', type: 'password', placeholder: '新增可选；编辑留空不修改' },
                    { name: 'lastActiveTime', label: '最后活跃时间', placeholder: '2026-12-09 18:30:00', help: '留空表示不记录；支持 yyyy-MM-dd HH:mm:ss' }
                ]);
            }
        },
        '/admin/api/tasks': {
            title: '任务',
            label: function (row) { return row && row.taskId ? row.taskId : '该任务'; },
            fields: function (done) {
                done([
                    { name: 'id', type: 'hidden' },
                    { name: 'taskId', label: '任务ID', required: true },
                    { name: 'traceId', label: 'traceId' },
                    { name: 'taskType', label: '任务类型', placeholder: 'COLLECT / UPLOAD / CHAT' },
                    { name: 'taskStatus', label: '任务状态', placeholder: 'PENDING / RUNNING / SUCCESS' },
                    { name: 'targetCount', label: '目标数量', type: 'number', min: 0, value: 0 },
                    { name: 'foundCount', label: '已找到', type: 'number', min: 0, value: 0 },
                    { name: 'uploadedCount', label: '已上传', type: 'number', min: 0, value: 0 },
                    { name: 'idempotencyKey', label: '幂等键' },
                    { name: 'paramsPayload', label: '任务参数', type: 'textarea', col: 12, rows: 3 },
                    { name: 'resultPayload', label: '任务结果', type: 'textarea', col: 12, rows: 3 }
                ]);
            },
            defaults: function () { return { targetCount: 0, foundCount: 0, uploadedCount: 0 }; }
        },
        '/admin/api/candidates': {
            title: '候选人',
            label: function (row) { return row && row.candidateName ? row.candidateName : '该候选人'; },
            fields: function (done) {
                done([
                    { name: 'id', type: 'hidden' },
                    { name: 'candidateName', label: '姓名', required: true },
                    { name: 'candidateJob', label: '职位' },
                    { name: 'candidateSource', label: '来源渠道' },
                    { name: 'candidateChatStatus', label: '沟通状态', placeholder: '已沟通 / 未回复' },
                    { name: 'candidateContact', label: '联系方式' },
                    { name: 'candidateLastChatTime', label: '最近沟通时间', placeholder: '2026-12-09 10:00:00' },
                    { name: 'candidateOnlineLink', label: '在线链接', type: 'url', placeholder: 'https://' },
                    { name: 'candidateIsUploaded', label: '已入库', type: 'checkbox' },
                    { name: 'candidateDescription', label: '候选人描述', type: 'textarea', col: 12, rows: 2 },
                    { name: 'candidateResume', label: '简历正文', type: 'textarea', col: 12, rows: 4 }
                ]);
            },
            defaults: function () { return { candidateIsUploaded: false }; }
        }
    };

    function crudContext(element) {
        var $element = $(element);
        var $table = $element.closest('.page-card').find('table[data-dt]').first();
        if (!$table.length && $element.is('table[data-dt]')) {
            $table = $element;
        }
        var resource = $table.attr('data-crud-resource') || $element.attr('data-crud-resource');
        return { resource: resource, table: $table, api: $table.data('dtApi'), config: CRUD[resource] };
    }

    function openCrudForm(element, id) {
        var context = crudContext(element);
        if (!context.resource || !context.config) {
            toast('当前页面未配置新增/编辑表单', 'danger');
            return;
        }
        context.config.fields(function (fields) {
            var load = id ? ajaxJson(context.resource + '/' + id, 'GET') : $.Deferred().resolve({}).promise();
            load.done(function (detail) {
                var initial = $.extend({}, context.config.defaults ? context.config.defaults() : {}, detail || {});
                $.adminModal.open({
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
                        var body = $.extend({}, payload);
                        delete body.id;
                        return ajaxJson(id ? context.resource + '/' + id : context.resource,
                            id ? 'PUT' : 'POST', body);
                    }
                });
            }).fail(handleError);
        });
    }

    function deleteCrudRecord(element, id) {
        var context = crudContext(element);
        if (!context.resource || !context.config) {
            toast('当前页面未配置删除操作', 'danger');
            return;
        }
        var row = context.api ? context.api.row($(element).closest('tr')).data() : null;
        var label = context.config.label ? context.config.label(row || {}) : '该记录';
        $.adminModal.confirm({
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

    $(document).on('click', '[data-crud-add]', function () {
        openCrudForm(this, null);
    });

    $(document).on('click', '[data-crud-edit]', function () {
        openCrudForm(this, $(this).attr('data-id'));
    });

    $(document).on('click', '[data-crud-delete]', function () {
        deleteCrudRecord(this, $(this).attr('data-id'));
    });

    /* ---------------- 局部导航 ---------------- */

    function setActiveMenu() {
        var path = location.pathname;
        if (path === url('/admin') || path === url('/admin/')) {
            path = url('/admin/dashboard');
        }
        $('.admin-sidebar .nav-link').each(function () {
            var linkPath = new URL(this.href, location.origin).pathname;
            $(this).toggleClass('active', linkPath === path);
        });
    }

    function loadPage(href, pushState) {
        if ($.adminModal && $.adminModal.closeAll) {
            $.adminModal.closeAll();
        }
        $.ajax({
            url: href,
            method: 'GET',
            headers: { 'X-Partial': '1' },
            dataType: 'html'
        }).done(function (html) {
            var $content = $(html);
            if (!$content.length) {
                return;
            }
            // 销毁旧表格，防止游离的 DataTables 实例继续监听 resize 并访问已移除的行
            $('#page-content table[data-dt]').each(function () {
                var api = $(this).data('dtApi');
                if (api) {
                    api.destroy();
                    $(this).removeData('dtApi');
                }
            });
            $('#page-content').replaceWith($content);
            setActiveMenu();
            initTables();
            if (pushState !== false) {
                history.pushState({}, '', href);
            }
            window.scrollTo(0, 0);
        }).fail(handleError);
    }

    $(document).on('click', 'a[data-partial]', function (event) {
        if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) {
            return;
        }
        event.preventDefault();
        loadPage($(this).attr('href'));
    });

    $(window).on('popstate', function () {
        loadPage(location.pathname + location.search, false);
    });

    /* ---------------- 用户启停 ---------------- */

    $(document).on('click', '.btn-user-toggle', function () {
        var $btn = $(this);
        var id = $btn.attr('data-id');
        var enabled = $btn.attr('data-enabled') === 'true';
        var action = enabled ? '停用' : '启用';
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

    $(function () {
        setActiveMenu();
        initTables();
    });
})(jQuery);
