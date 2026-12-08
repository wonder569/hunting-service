/**
 * 页面组件集合（纯静态 / 全局变量模式，无构建）
 * 依赖：window.HuntingApi
 */
(function (global) {
  'use strict';

  var api = global.HuntingApi;

  // ---------- 通用工具 ----------
  function tagType(val) {
    if (val === true || val === 'true') return 'success';
    if (val === false || val === 'false') return 'danger';
    var s = String(val == null ? '' : val).toUpperCase();
    if (/PENDING|WAIT|QUEUE/.test(s)) return 'warning';
    if (/SUCCESS|COMPLET|FINISH|NORMAL|ACTIVE|RUNNING/.test(s)) return 'success';
    if (/FAIL|ERROR|EXCEPTION/.test(s)) return 'danger';
    if (/CANCEL|PAUSE|STOP|DISABLE/.test(s)) return 'info';
    return '';
  }

  function formatDate(val) {
    if (!val) return '';
    var d = new Date(val);
    if (isNaN(d.getTime())) return val;
    var pad = function (n) { return n < 10 ? '0' + n : '' + n; };
    return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate())
      + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
  }

  function emptyForm(fields) {
    var f = {};
    fields.forEach(function (x) { f[x.prop] = x.type === 'number' ? null : ''; });
    return f;
  }

  // ---------- 通用 CRUD 页面工厂 ----------
  function createCrudPage(cfg) {
    return {
      template: [
        '<div class="page-card">',
        '  <el-card shadow="never">',
        '    <div class="toolbar">',
        '      <el-input v-model="keyword" :placeholder="searchPlaceholder" clearable style="width:240px" @keyup.enter="loadData" @clear="loadData"></el-input>',
        '      <el-button type="primary" @click="loadData" :loading="loading">查询</el-button>',
        '      <div style="flex:1"></div>',
        '      <el-button type="success" @click="openDialog()">新增</el-button>',
        '    </div>',
        '    <el-table :data="tableData" v-loading="loading" border stripe style="width:100%;margin-top:12px">',
        '      <el-table-column v-for="col in columns" :key="col.prop" :prop="col.prop" :label="col.label" :width="col.width" show-overflow-tooltip>',
        '        <template #default="scope">',
        '          <el-tag v-if="col.type === \'tag\'" :type="tagType(scope.row[col.prop])" size="small">{{ scope.row[col.prop] }}</el-tag>',
        '          <span v-else-if="col.type === \'date\'">{{ formatDate(scope.row[col.prop]) }}</span>',
        '          <span v-else>{{ scope.row[col.prop] }}</span>',
        '        </template>',
        '      </el-table-column>',
        '      <el-table-column label="操作" width="150" fixed="right">',
        '        <template #default="scope">',
        '          <el-button size="small" @click="openDialog(scope.row)">编辑</el-button>',
        '          <el-button size="small" type="danger" @click="handleDelete(scope.row)">删除</el-button>',
        '        </template>',
        '      </el-table-column>',
        '    </el-table>',
        '    <div style="margin-top:12px;text-align:right">',
        '      <el-pagination background layout="total, sizes, prev, pager, next, jumper" :total="total" :page-size="pageSize" :current-page="page" :page-sizes="[10,20,50,100]" @current-change="onPageChange" @size-change="onSizeChange"></el-pagination>',
        '    </div>',
        '  </el-card>',
        '  <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px" @closed="onDialogClosed">',
        '    <el-form :model="form" label-width="120px">',
        '      <el-form-item v-for="f in formFields" :key="f.prop" :label="f.label">',
        '        <el-input v-if="!f.type || f.type === \'input\'" v-model="form[f.prop]" :placeholder="f.placeholder" show-password></el-input>',
        '        <el-input v-else-if="f.type === \'textarea\'" type="textarea" :rows="3" v-model="form[f.prop]" :placeholder="f.placeholder"></el-input>',
        '        <el-input-number v-else-if="f.type === \'number\'" v-model="form[f.prop]" :min="f.min !== undefined ? f.min : 0" controls-position="right" style="width:100%"></el-input-number>',
        '        <el-select v-else-if="f.type === \'select\'" v-model="form[f.prop]" style="width:100%">',
        '          <el-option v-for="o in f.options" :key="o.value" :label="o.label" :value="o.value"></el-option>',
        '        </el-select>',
        '      </el-form-item>',
        '    </el-form>',
        '    <template #footer>',
        '      <el-button @click="dialogVisible = false">取消</el-button>',
        '      <el-button type="primary" :loading="submitting" @click="submitForm">确定</el-button>',
        '    </template>',
        '  </el-dialog>',
        '</div>'
      ].join(''),
      data: function () {
        return {
          keyword: '',
          searchPlaceholder: cfg.searchPlaceholder || '输入关键字搜索',
          columns: cfg.columns,
          formFields: cfg.formFields,
          tableData: [],
          total: 0,
          page: 1,
          pageSize: 10,
          loading: false,
          dialogVisible: false,
          dialogTitle: '新增',
          submitting: false,
          editingId: null,
          form: emptyForm(cfg.formFields)
        };
      },
      methods: {
        tagType: tagType,
        formatDate: formatDate,
        loadData: function () {
          var self = this;
          self.loading = true;
          api.list(cfg.resource, { page: self.page, pageSize: self.pageSize, keyword: self.keyword })
            .then(function (res) {
              self.tableData = res.items || [];
              self.total = res.total || 0;
            })
            .catch(function (e) { self.$msg.error(e.message); })
            .finally(function () { self.loading = false; });
        },
        onPageChange: function (p) { this.page = p; this.loadData(); },
        onSizeChange: function (s) { this.pageSize = s; this.page = 1; this.loadData(); },
        openDialog: function (row) {
          this.editingId = row ? row.id : null;
          this.dialogTitle = row ? '编辑' : '新增';
          if (row) {
            var f = emptyForm(this.formFields);
            var self = this;
            this.formFields.forEach(function (x) {
              var v = row[x.prop];
              f[x.prop] = (v === undefined || v === null) ? (x.type === 'number' ? null : '') : v;
            });
            this.form = f;
          } else {
            this.form = emptyForm(this.formFields);
          }
          this.dialogVisible = true;
        },
        onDialogClosed: function () { this.form = emptyForm(this.formFields); },
        submitForm: function () {
          var self = this;
          self.submitting = true;
          var body = {};
          self.formFields.forEach(function (x) { body[x.prop] = self.form[x.prop]; });
          var p = self.editingId
            ? api.update(cfg.resource, self.editingId, body)
            : api.create(cfg.resource, body);
          p.then(function () {
            self.$msg.success(self.editingId ? '修改成功' : '新增成功');
            self.dialogVisible = false;
            self.loadData();
          }).catch(function (e) { self.$msg.error(e.message); })
            .finally(function () { self.submitting = false; });
        },
        handleDelete: function (row) {
          var self = this;
          self.$confirm('确认删除该条记录吗？', '提示', { type: 'warning' })
            .then(function () {
              return api.remove(cfg.resource, row.id);
            }).then(function () {
              self.$msg.success('删除成功');
              self.loadData();
            }).catch(function (e) {
              if (e !== 'cancel') self.$msg.error(e.message || '删除失败');
            });
        }
      },
      mounted: function () { this.loadData(); }
    };
  }

  // ---------- 各业务页面配置 ----------
  var boolOptions = [
    { label: '启用', value: true },
    { label: '禁用', value: false }
  ];

  var PageTask = createCrudPage({
    resource: '/tasks',
    searchPlaceholder: '任务ID / 类型 / 状态',
    columns: [
      { prop: 'id', label: 'ID', width: 70 },
      { prop: 'taskId', label: '任务ID' },
      { prop: 'traceId', label: 'TraceID' },
      { prop: 'taskType', label: '类型', width: 110 },
      { prop: 'taskStatus', label: '状态', width: 110, type: 'tag' },
      { prop: 'targetCount', label: '目标数', width: 90 },
      { prop: 'foundCount', label: '已找到', width: 90 },
      { prop: 'uploadedCount', label: '已上传', width: 90 }
    ],
    formFields: [
      { prop: 'taskId', label: '任务ID' },
      { prop: 'traceId', label: 'TraceID' },
      { prop: 'idempotencyKey', label: '幂等键' },
      { prop: 'taskType', label: '任务类型' },
      { prop: 'taskStatus', label: '任务状态' },
      { prop: 'targetCount', label: '目标数量', type: 'number' },
      { prop: 'foundCount', label: '已找到数量', type: 'number' },
      { prop: 'uploadedCount', label: '已上传数量', type: 'number' },
      { prop: 'paramsPayload', label: '任务参数', type: 'textarea' },
      { prop: 'resultPayload', label: '任务结果', type: 'textarea' }
    ]
  });

  var PageAccount = createCrudPage({
    resource: '/accounts',
    searchPlaceholder: '账号 / 持有人 / 描述',
    columns: [
      { prop: 'id', label: 'ID', width: 70 },
      { prop: 'accountNumber', label: '账号' },
      { prop: 'accountUsername', label: '持有人' },
      { prop: 'accountDesc', label: '描述' },
      { prop: 'chatProps', label: '聊天道具', width: 100 },
      { prop: 'relateChannel', label: '关联渠道', width: 100 },
      { prop: 'relateEdgeNode', label: '关联节点', width: 100 }
    ],
    formFields: [
      { prop: 'accountNumber', label: '账号' },
      { prop: 'accountPassword', label: '账号密码' },
      { prop: 'accountUsername', label: '账号持有人' },
      { prop: 'accountDesc', label: '账号描述' },
      { prop: 'chatProps', label: '聊天道具数量', type: 'number' },
      { prop: 'relateChannel', label: '关联渠道ID', type: 'number' },
      { prop: 'relateEdgeNode', label: '关联节点ID', type: 'number' }
    ]
  });

  var PageChannel = createCrudPage({
    resource: '/channels',
    searchPlaceholder: '渠道名称 / URL / 登录类型',
    columns: [
      { prop: 'id', label: 'ID', width: 70 },
      { prop: 'channelName', label: '渠道名称' },
      { prop: 'channelUrl', label: '渠道URL' },
      { prop: 'loginType', label: '登录类型', width: 120 },
      { prop: 'weight', label: '权重', width: 90 },
      { prop: 'channelDesc', label: '描述' }
    ],
    formFields: [
      { prop: 'channelName', label: '渠道名称' },
      { prop: 'channelUrl', label: '渠道URL' },
      { prop: 'loginType', label: '登录类型' },
      { prop: 'weight', label: '权重', type: 'number' },
      { prop: 'channelDesc', label: '渠道描述', type: 'textarea' }
    ]
  });

  var PageEdgeNode = createCrudPage({
    resource: '/edge-nodes',
    searchPlaceholder: '节点名称 / URL',
    columns: [
      { prop: 'id', label: 'ID', width: 70 },
      { prop: 'nodeName', label: '节点名称' },
      { prop: 'nodeUrl', label: '节点URL' },
      { prop: 'lastActiveTime', label: '最后活跃', width: 170, type: 'date' }
    ],
    formFields: [
      { prop: 'nodeName', label: '节点名称' },
      { prop: 'nodeUrl', label: '节点URL' },
      { prop: 'nodeToken', label: '节点Token' }
    ]
  });

  var PagePlayBook = createCrudPage({
    resource: '/playbooks',
    searchPlaceholder: '标题 / 描述',
    columns: [
      { prop: 'id', label: 'ID', width: 70 },
      { prop: 'title', label: '剧本标题' },
      { prop: 'description', label: '描述' },
      { prop: 'relateChannel', label: '关联渠道', width: 100 }
    ],
    formFields: [
      { prop: 'title', label: '剧本标题' },
      { prop: 'description', label: '剧本描述' },
      { prop: 'detail', label: '剧本详情', type: 'textarea' },
      { prop: 'relateChannel', label: '关联渠道ID', type: 'number' }
    ]
  });

  var PageUser = createCrudPage({
    resource: '/users',
    searchPlaceholder: '用户名 / 邮箱 / 手机号',
    columns: [
      { prop: 'id', label: 'ID', width: 70 },
      { prop: 'username', label: '用户名' },
      { prop: 'email', label: '邮箱' },
      { prop: 'phone', label: '手机号' },
      { prop: 'enabled', label: '状态', width: 100, type: 'tag' }
    ],
    formFields: [
      { prop: 'username', label: '用户名' },
      { prop: 'password', label: '密码' },
      { prop: 'email', label: '邮箱' },
      { prop: 'phone', label: '手机号' },
      { prop: 'enabled', label: '是否启用', type: 'select', options: boolOptions }
    ]
  });

  // ---------- 仪表盘 ----------
  var PageDashboard = {
    template: [
      '<div>',
      '  <el-row :gutter="16">',
      '    <el-col :span="6" v-for="c in cards" :key="c.label">',
      '      <el-card shadow="hover" class="stat-card">',
      '        <div class="stat-label">{{ c.label }}</div>',
      '        <div class="stat-value">{{ c.value }}</div>',
      '      </el-card>',
      '    </el-col>',
      '  </el-row>',
      '  <el-card shadow="never" style="margin-top:16px">',
      '    <template #header><b>系统说明</b></template>',
      '    <p>猎头服务管理后台 · 基于 Vue3 + Element Plus（本地 CDN 资源）。</p>',
      '    <ul>',
      '      <li>消费 RocketMQ 寻人任务，落库后由调度器分发到边缘节点账号。</li>',
      '      <li>通过 MCP 协议调用边缘节点工具，执行寻人 / 发布岗位 / 聊天采集。</li>',
      '      <li>Quartz 定时任务驱动 ChatJob 周期性采集聊天数据。</li>',
      '    </ul>',
      '  </el-card>',
      '</div>'
    ].join(''),
    data: function () {
      return {
        cards: [
          { label: '任务总数', value: 0 },
          { label: '账号总数', value: 0 },
          { label: '渠道总数', value: 0 },
          { label: '边缘节点', value: 0 }
        ]
      };
    },
    mounted: function () {
      var self = this;
      var map = [
        { idx: 0, res: '/tasks' },
        { idx: 1, res: '/accounts' },
        { idx: 2, res: '/channels' },
        { idx: 3, res: '/edge-nodes' }
      ];
      map.forEach(function (m) {
        api.list(m.res, { page: 1, pageSize: 1 }).then(function (r) {
          self.cards[m.idx].value = r.total || 0;
        }).catch(function () {});
      });
    }
  };

  // ---------- Quartz 定时任务 ----------
  var PageQuartz = {
    template: [
      '<div class="page-card">',
      '  <el-card shadow="never">',
      '    <div class="toolbar">',
      '      <span style="color:#666">Quartz 调度任务</span>',
      '      <div style="flex:1"></div>',
      '      <el-button type="success" @click="openDialog()">新增任务</el-button>',
      '      <el-button @click="loadData" :loading="loading">刷新</el-button>',
      '    </div>',
      '    <el-table :data="tableData" v-loading="loading" border stripe style="width:100%;margin-top:12px">',
      '      <el-table-column prop="name" label="任务名" width="160"></el-table-column>',
      '      <el-table-column prop="group" label="分组" width="120"></el-table-column>',
      '      <el-table-column prop="className" label="任务类"></el-table-column>',
      '      <el-table-column prop="schedule" label="调度表达式" width="180"></el-table-column>',
      '      <el-table-column prop="scheduleType" label="类型" width="90"></el-table-column>',
      '      <el-table-column label="状态" width="90">',
      '        <template #default="scope"><el-tag :type="tagType(scope.row.state)" size="small">{{ scope.row.state }}</el-tag></template>',
      '      </el-table-column>',
      '      <el-table-column label="下次触发" width="170">',
      '        <template #default="scope">{{ formatDate(scope.row.nextFireTime) }}</template>',
      '      </el-table-column>',
      '      <el-table-column label="上次触发" width="170">',
      '        <template #default="scope">{{ formatDate(scope.row.previousFireTime) }}</template>',
      '      </el-table-column>',
      '      <el-table-column label="操作" width="260" fixed="right">',
      '        <template #default="scope">',
      '          <el-button size="small" @click="openDialog(scope.row)">编辑</el-button>',
      '          <el-button size="small" type="warning" v-if="scope.row.state !== \'PAUSED\'" @click="act(scope.row, \'pause\')">暂停</el-button>',
      '          <el-button size="small" type="success" v-else @click="act(scope.row, \'resume\')">恢复</el-button>',
      '          <el-button size="small" @click="act(scope.row, \'trigger\')">触发</el-button>',
      '          <el-button size="small" type="danger" @click="act(scope.row, \'delete\')">删除</el-button>',
      '        </template>',
      '      </el-table-column>',
      '    </el-table>',
      '  </el-card>',
      '  <el-dialog v-model="dialogVisible" :title="editing ? \'编辑任务\' : \'新增任务\'" width="560px" @closed="resetForm">',
      '    <el-form :model="form" label-width="120px">',
      '      <el-form-item label="任务名"><el-input v-model="form.name" :disabled="editing"></el-input></el-form-item>',
      '      <el-form-item label="分组"><el-input v-model="form.group" :disabled="editing"></el-input></el-form-item>',
      '      <el-form-item label="任务类"><el-input v-model="form.className" placeholder="如 com.rfkj.huntingserver.quartz.ChatJob"></el-input></el-form-item>',
      '      <el-form-item label="描述"><el-input v-model="form.description"></el-input></el-form-item>',
      '      <el-form-item label="调度类型">',
      '        <el-select v-model="form.scheduleType" style="width:100%">',
      '          <el-option label="CRON 表达式" value="CRON"></el-option>',
      '          <el-option label="固定间隔(秒)" value="INTERVAL"></el-option>',
      '        </el-select>',
      '      </el-form-item>',
      '      <el-form-item label="Cron 表达式" v-if="form.scheduleType === \'CRON\'"><el-input v-model="form.cronExpression" placeholder="如 0 0/5 * * * ?"></el-input></el-form-item>',
      '      <el-form-item label="间隔秒数" v-if="form.scheduleType === \'INTERVAL\'"><el-input-number v-model="form.intervalSeconds" :min="1" controls-position="right" style="width:100%"></el-input-number></el-form-item>',
      '    </el-form>',
      '    <template #footer>',
      '      <el-button @click="dialogVisible = false">取消</el-button>',
      '      <el-button type="primary" :loading="submitting" @click="submitForm">确定</el-button>',
      '    </template>',
      '  </el-dialog>',
      '</div>'
    ].join(''),
    data: function () {
      return {
        tableData: [],
        loading: false,
        dialogVisible: false,
        editing: false,
        submitting: false,
        form: { name: '', group: '', className: '', description: '', scheduleType: 'CRON', cronExpression: '', intervalSeconds: 60 }
      };
    },
    methods: {
      tagType: tagType,
      formatDate: formatDate,
      loadData: function () {
        var self = this;
        self.loading = true;
        api.quartzList().then(function (list) {
          self.tableData = list || [];
        }).catch(function (e) { self.$msg.error(e.message); })
          .finally(function () { self.loading = false; });
      },
      resetForm: function () {
        this.form = { name: '', group: '', className: '', description: '', scheduleType: 'CRON', cronExpression: '', intervalSeconds: 60 };
        this.editing = false;
      },
      openDialog: function (row) {
        if (row) {
          this.editing = true;
          this.form = {
            name: row.name, group: row.group, className: row.className || '',
            description: row.description || '', scheduleType: row.scheduleType || 'CRON',
            cronExpression: row.cronExpression || '', intervalSeconds: row.intervalSeconds || 60
          };
        } else {
          this.resetForm();
        }
        this.dialogVisible = true;
      },
      submitForm: function () {
        var self = this;
        if (!self.form.name || !self.form.group || !self.form.className) {
          self.$msg.warning('任务名 / 分组 / 任务类 为必填');
          return;
        }
        var body = {
          name: self.form.name, group: self.form.group, className: self.form.className,
          description: self.form.description, scheduleType: self.form.scheduleType,
          cronExpression: self.form.scheduleType === 'CRON' ? self.form.cronExpression : null,
          intervalSeconds: self.form.scheduleType === 'INTERVAL' ? self.form.intervalSeconds : null
        };
        self.submitting = true;
        var p = self.editing ? api.quartzUpdate(self.form.group, self.form.name, body) : api.quartzCreate(body);
        p.then(function () {
          self.$msg.success(self.editing ? '修改成功' : '新增成功');
          self.dialogVisible = false;
          self.loadData();
        }).catch(function (e) { self.$msg.error(e.message); })
          .finally(function () { self.submitting = false; });
      },
      act: function (row, type) {
        var self = this;
        var go = function () {
          var p;
          if (type === 'pause') p = api.quartzPause(row.group, row.name);
          else if (type === 'resume') p = api.quartzResume(row.group, row.name);
          else if (type === 'trigger') p = api.quartzTrigger(row.group, row.name);
          else p = api.quartzDelete(row.group, row.name);
          return p.then(function () { self.$msg.success('操作成功'); self.loadData(); });
        };
        if (type === 'delete') {
          self.$confirm('确认删除任务 ' + row.name + ' 吗？', '提示', { type: 'warning' })
            .then(go).catch(function (e) { if (e !== 'cancel') self.$msg.error(e.message || '操作失败'); });
        } else {
          go().catch(function (e) { self.$msg.error(e.message || '操作失败'); });
        }
      }
    },
    mounted: function () { this.loadData(); }
  };

  global.HuntingViews = {
    PageDashboard: PageDashboard,
    PageTask: PageTask,
    PageAccount: PageAccount,
    PageChannel: PageChannel,
    PageEdgeNode: PageEdgeNode,
    PagePlayBook: PagePlayBook,
    PageUser: PageUser,
    PageQuartz: PageQuartz
  };
})(window);
