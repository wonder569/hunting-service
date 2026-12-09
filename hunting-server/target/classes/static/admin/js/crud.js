/**
 * 通用 CRUD 局部刷新渲染器（jQuery + Bootstrap 5）。
 * 每个实体页面只需配置 columns / formFields 等，数据加载与渲染全部 AJAX 局部刷新，不整页跳转。
 *
 * 配置示例：
 *   Crud.init({
 *     resource: 'tasks',                 // REST 资源名（相对 context-path）
 *     keywordPlaceholder: '任务ID/类型',
 *     columns: [ {field:'id',title:'ID',width:'70px'}, {field:'taskStatus',title:'状态',type:'badge'} ],
 *     formFields: [ {name:'taskId',label:'任务ID',type:'text'}, {name:'enabled',label:'启用',type:'select',options:[...]} ],
 *     paginated: true,                   // 默认 true；false 时接口直接返回数组（如 Quartz）
 *     actions: [ {label:'编辑', class:'...', run:function(row,ctx){ctx.edit(row);}} ],  // 可选，默认 编辑/删除
 *     editUrl: function(row){ return 'quartz/jobs/'+row.group+'/'+row.name; }  // 可选自定义编辑/删除 URL
 *   });
 */
var Crud = (function () {
  'use strict';

  function uid(res) { return 'crud-' + String(res).replace(/[^a-zA-Z0-9]/g, '_'); }

  function defaultActions() {
    return [
      { label: '编辑', class: 'btn btn-sm btn-outline-primary', run: function (row, ctx) { ctx.edit(row); } },
      { label: '删除', class: 'btn btn-sm btn-outline-danger', run: function (row, ctx) { ctx.remove(row); } }
    ];
  }

  function buildForm(cfg) {
    var html = '';
    (cfg.formFields || []).forEach(function (f) {
      html += '<div class="mb-3"><label class="form-label">' + f.label + '</label>';
      if (f.type === 'textarea') {
        html += '<textarea class="form-control crud-field" data-name="' + f.name + '" rows="3"></textarea>';
      } else if (f.type === 'select') {
        html += '<select class="form-select crud-field" data-name="' + f.name + '">';
        (f.options || []).forEach(function (o) { html += '<option value="' + o.value + '">' + o.label + '</option>'; });
        html += '</select>';
      } else if (f.type === 'number') {
        html += '<input type="number" class="form-control crud-field" data-name="' + f.name + '">';
      } else if (f.type === 'password') {
        html += '<input type="password" class="form-control crud-field" data-name="' + f.name + '" autocomplete="new-password">';
      } else {
        html += '<input type="text" class="form-control crud-field" data-name="' + f.name + '">';
      }
      html += '</div>';
    });
    return html;
  }

  function init(cfg) {
    cfg.paginated = cfg.paginated !== false;
    cfg.actions = cfg.actions || defaultActions();
    var ctx = {
      cfg: cfg,
      state: { page: 1, pageSize: 10, keyword: '', total: 0, editingRow: null },
      id: uid(cfg.resource),
      $root: $(cfg.container || '#crud-root')
    };
    renderSkeleton(ctx);
    bindEvents(ctx);
    load(ctx);
  }

  function renderSkeleton(ctx) {
    var cfg = ctx.cfg, $root = ctx.$root;
    var thead = '';
    (cfg.columns || []).forEach(function (c) {
      thead += '<th style="' + (c.width ? 'width:' + c.width : '') + '">' + c.title + '</th>';
    });
    thead += '<th class="col-actions">操作</th>';
    var colCount = (cfg.columns || []).length + 1;

    $root.html(
      '<div class="page-card">' +
        '<div class="crud-toolbar">' +
          '<input type="text" class="form-control crud-keyword" placeholder="' + (cfg.keywordPlaceholder || '输入关键字搜索') + '" style="width:240px">' +
          '<button class="btn btn-primary btn-search">查询</button>' +
          '<button class="btn btn-success btn-add ms-auto">新增</button>' +
        '</div>' +
        '<div class="table-wrap">' +
          '<table class="table table-bordered table-hover data-table">' +
            '<thead><tr>' + thead + '</tr></thead>' +
            '<tbody class="crud-tbody"><tr class="empty-row"><td colspan="' + colCount + '">加载中...</td></tr></tbody>' +
          '</table>' +
        '</div>' +
        (cfg.paginated
          ? '<div class="pagination-wrap"><span class="total crud-total"></span><nav><ul class="pagination pagination-sm crud-pager mb-0"></ul></nav></div>'
          : '') +
      '</div>' +
      '<div class="modal fade" id="' + ctx.id + '-modal" tabindex="-1">' +
        '<div class="modal-dialog"><div class="modal-content">' +
          '<div class="modal-header"><h5 class="modal-title crud-modal-title">新增</h5><button type="button" class="btn-close" data-bs-dismiss="modal"></button></div>' +
          '<div class="modal-body"><form class="crud-form">' + buildForm(cfg) + '</form></div>' +
          '<div class="modal-footer"><button type="button" class="btn btn-secondary" data-bs-dismiss="modal">取消</button><button type="button" class="btn btn-primary crud-submit">确定</button></div>' +
        '</div></div>' +
      '</div>'
    );
  }

  function actionCtx(ctx) {
    return {
      reload: function () { load(ctx); },
      edit: function (row) { openForm(ctx, row); },
      remove: function (row) { removeRow(ctx, row); },
      action: function (suffix, row) {
        var cfg = ctx.cfg;
        var base = cfg.editUrl ? cfg.editUrl(row) : (cfg.resource + '/' + row[cfg.idField || 'id']);
        Admin.ajax({ url: Admin.apiUrl(base + '/' + suffix), method: 'POST' })
          .done(function () { Admin.toast('操作成功'); load(ctx); })
          .fail(function (xhr) { Admin.toast(errMsg(xhr), 'danger'); });
      }
    };
  }

  function bindEvents(ctx) {
    var cfg = ctx.cfg, $root = ctx.$root, state = ctx.state;
    var $kw = $root.find('.crud-keyword');
    $root.find('.btn-search').on('click', function () { state.page = 1; state.keyword = $kw.val(); load(ctx); });
    $kw.on('keydown', function (e) { if (e.key === 'Enter') { state.page = 1; state.keyword = $kw.val(); load(ctx); } });
    $root.find('.btn-add').on('click', function () { openForm(ctx, null); });
    $root.find('.crud-submit').on('click', function () { submitForm(ctx); });
    $root.on('click', '.crud-pager .page-link', function () {
      var p = $(this).data('page');
      if (p && p !== state.page) { state.page = p; load(ctx); }
    });
  }

  function load(ctx) {
    var cfg = ctx.cfg, state = ctx.state, $root = ctx.$root;
    var $tbody = $root.find('.crud-tbody');
    var colCount = (cfg.columns || []).length + 1;
    $tbody.html('<tr class="empty-row"><td colspan="' + colCount + '">加载中...</td></tr>');
    var params = {};
    if (cfg.paginated) { params.page = state.page; params.pageSize = state.pageSize; }
    if (state.keyword) params.keyword = state.keyword;
    var qs = $.param(params);
    Admin.ajax({ url: Admin.apiUrl(cfg.resource) + (qs ? '?' + qs : ''), method: 'GET' })
      .done(function (res) {
        var list = cfg.paginated ? (res.items || []) : (res || []);
        state.total = cfg.paginated ? (res.total || 0) : list.length;
        renderRows(ctx, list);
        if (cfg.paginated) renderPager(ctx);
      })
      .fail(function () { $tbody.html('<tr class="empty-row"><td colspan="' + colCount + '">加载失败</td></tr>'); });
  }

  function renderRows(ctx, list) {
    var cfg = ctx.cfg, $root = ctx.$root;
    var $tbody = $root.find('.crud-tbody');
    var colCount = (cfg.columns || []).length + 1;
    if (!list.length) { $tbody.html('<tr class="empty-row"><td colspan="' + colCount + '">暂无数据</td></tr>'); return; }
    var html = '';
    list.forEach(function (row) {
      html += '<tr>';
      (cfg.columns || []).forEach(function (c) {
        var val = row[c.field];
        var cell;
        if (c.type === 'badge') cell = '<span class="badge badge-status ' + Admin.badgeClass(val) + '">' + (val == null ? '' : val) + '</span>';
        else if (c.type === 'date') cell = Admin.formatDate(val);
        else cell = (val == null ? '' : String(val));
        html += '<td>' + cell + '</td>';
      });
      html += '<td class="col-actions">';
      var c = actionCtx(ctx);
      (cfg.actions || []).forEach(function (a) {
        html += '<button class="' + (a.class || 'btn btn-sm btn-outline-secondary') + ' me-1 crud-action" data-label="' + a.label + '" data-row="' + encodeURIComponent(JSON.stringify(row)) + '">' + a.label + '</button>';
      });
      html += '</td></tr>';
    });
    $tbody.html(html);
    $tbody.find('.crud-action').each(function () {
      var $b = $(this), label = $b.data('label');
      var row; try { row = JSON.parse(decodeURIComponent($b.data('row'))); } catch (e) { row = {}; }
      var action = (cfg.actions || []).filter(function (a) { return a.label === label; })[0];
      if (action) $b.on('click', function () { action.run(row, actionCtx(ctx)); });
    });
  }

  function renderPager(ctx) {
    var state = ctx.state, $root = ctx.$root;
    var total = state.total, page = state.page, size = state.pageSize;
    var pages = Math.max(1, Math.ceil(total / size));
    $root.find('.crud-total').text('共 ' + total + ' 条');
    var html = '';
    html += '<li class="page-item ' + (page <= 1 ? 'disabled' : '') + '"><a class="page-link" href="javascript:;" data-page="' + (page - 1) + '">上一页</a></li>';
    var start = Math.max(1, page - 2), end = Math.min(pages, page + 2);
    for (var i = start; i <= end; i++) html += '<li class="page-item ' + (i === page ? 'active' : '') + '"><a class="page-link" href="javascript:;" data-page="' + i + '">' + i + '</a></li>';
    html += '<li class="page-item ' + (page >= pages ? 'disabled' : '') + '"><a class="page-link" href="javascript:;" data-page="' + (page + 1) + '">下一页</a></li>';
    $root.find('.crud-pager').html(html);
  }

  function openForm(ctx, row) {
    var $root = ctx.$root;
    ctx.state.editingRow = row;
    $root.find('.crud-modal-title').text(row ? '编辑' : '新增');
    $root.find('.crud-field').each(function () {
      var $f = $(this), name = $f.data('name');
      $f.val(row ? (row[name] == null ? '' : row[name]) : '');
    });
    var modalEl = document.getElementById(ctx.id + '-modal');
    bootstrap.Modal.getOrCreateInstance(modalEl).show();
  }

  function submitForm(ctx) {
    var cfg = ctx.cfg, state = ctx.state, $root = ctx.$root;
    var body = {};
    $root.find('.crud-field').each(function () {
      var $f = $(this), name = $f.data('name'), v = $f.val();
      if ($f.attr('type') === 'number') body[name] = v === '' ? null : Number(v);
      else body[name] = v;
    });
    var row = state.editingRow;
    var url, method;
    if (row) {
      url = cfg.editUrl ? cfg.editUrl(row) : (cfg.resource + '/' + row[cfg.idField || 'id']);
      method = 'PUT';
    } else {
      url = cfg.resource; method = 'POST';
    }
    Admin.ajax({ url: Admin.apiUrl(url), method: method, data: body })
      .done(function () {
        Admin.toast(row ? '修改成功' : '新增成功');
        bootstrap.Modal.getInstance(document.getElementById(ctx.id + '-modal')).hide();
        load(ctx);
      })
      .fail(function (xhr) { Admin.toast(errMsg(xhr), 'danger'); });
  }

  function removeRow(ctx, row) {
    var cfg = ctx.cfg;
    Admin.confirm('确认删除该条记录吗？', function () {
      var url = cfg.editUrl ? cfg.editUrl(row) : (cfg.resource + '/' + row[cfg.idField || 'id']);
      Admin.ajax({ url: Admin.apiUrl(url), method: 'DELETE' })
        .done(function () { Admin.toast('删除成功'); load(ctx); })
        .fail(function (xhr) { Admin.toast(errMsg(xhr), 'danger'); });
    });
  }

  function errMsg(xhr) {
    try { return (xhr.responseJSON && xhr.responseJSON.message) || ('操作失败 (' + xhr.status + ')'); }
    catch (e) { return '操作失败'; }
  }

  return { init: init };
})();
