/**
 * 应用入口：创建 Vue 实例，注册 ElementPlus（含中文语言包 + 图标），配置路由
 * 依赖：Vue / VueRouter / ElementPlus / ElementPlusLocaleZhCn / ElementPlusIconsVue / HuntingApi / HuntingViews
 */
(function () {
  'use strict';

  var Vue = window.Vue;
  var VueRouter = window.VueRouter;
  var ElementPlus = window.ElementPlus;
  var Views = window.HuntingViews;
  var api = window.HuntingApi;

  // ---------- 登录页 ----------
  var LoginView = {
    template: [
      '<div class="login-wrap">',
      '  <el-card class="login-card" shadow="hover">',
      '    <div class="login-title">猎头服务管理后台</div>',
      '    <el-form :model="form" @submit.prevent="login">',
      '      <el-form-item>',
      '        <el-input v-model="form.username" placeholder="用户名" size="large"></el-input>',
      '      </el-form-item>',
      '      <el-form-item>',
      '        <el-input v-model="form.password" type="password" placeholder="密码" size="large" show-password @keyup.enter="login"></el-input>',
      '      </el-form-item>',
      '      <el-button type="primary" size="large" style="width:100%" :loading="loading" @click="login">登 录</el-button>',
      '    </el-form>',
      '    <div class="login-tip">默认账号由 t_user 表维护</div>',
      '  </el-card>',
      '</div>'
    ].join(''),
    data: function () {
      return { form: { username: '', password: '' }, loading: false };
    },
    methods: {
      login: function () {
        var self = this;
        if (!self.form.username || !self.form.password) {
          ElementPlus.ElMessage.warning('请输入用户名和密码');
          return;
        }
        self.loading = true;
        api.login(self.form.username, self.form.password)
          .then(function (res) {
            api.setToken(res.accessToken);
            localStorage.setItem('hunting_admin_user', res.username || self.form.username);
            ElementPlus.ElMessage.success('登录成功');
            var redirect = self.$route.query.redirect || '/dashboard';
            self.$router.replace(redirect);
          })
          .catch(function (e) { ElementPlus.ElMessage.error(e.message || '登录失败'); })
          .finally(function () { self.loading = false; });
      }
    }
  };

  // ---------- 主布局 ----------
  var menus = [
    { path: '/dashboard', title: '仪表盘', icon: 'Odometer' },
    { path: '/tasks', title: '任务管理', icon: 'List' },
    { path: '/accounts', title: '账号管理', icon: 'User' },
    { path: '/channels', title: '渠道管理', icon: 'Connection' },
    { path: '/edge-nodes', title: '边缘节点', icon: 'Cpu' },
    { path: '/playbooks', title: '剧本管理', icon: 'Document' },
    { path: '/users', title: '用户管理', icon: 'UserFilled' },
    { path: '/quartz-jobs', title: '定时任务', icon: 'Clock' }
  ];

  var LayoutView = {
    template: [
      '<el-container style="height:100vh">',
      '  <el-aside :width="collapsed ? \'64px\' : \'220px\'" class="app-aside">',
      '    <div class="app-logo">{{ collapsed ? \'猎\' : \'猎头管理后台\' }}</div>',
      '    <el-menu :default-active="$route.path" router background-color="#304156" text-color="#bfcbd9" active-text-color="#409EFF" :collapse="collapsed" :collapse-transition="false">',
      '      <el-menu-item v-for="m in menus" :key="m.path" :index="m.path">',
      '        <el-icon><component :is="m.icon"></component></el-icon>',
      '        <template #title>{{ m.title }}</template>',
      '      </el-menu-item>',
      '    </el-menu>',
      '  </el-aside>',
      '  <el-container>',
      '    <el-header class="app-header">',
      '      <div class="header-left">',
      '        <el-button text @click="collapsed = !collapsed">',
      '          <el-icon size="18"><Fold v-if="!collapsed"></Fold><Expand v-else></Expand></el-icon>',
      '        </el-button>',
      '        <el-breadcrumb separator="/">',
      '          <el-breadcrumb-item :to="{ path: \'/dashboard\' }">首页</el-breadcrumb-item>',
      '          <el-breadcrumb-item>{{ currentTitle }}</el-breadcrumb-item>',
      '        </el-breadcrumb>',
      '      </div>',
      '      <div class="header-right">',
      '        <el-dropdown @command="onCommand">',
      '          <span class="user-info">',
      '            <el-icon><UserFilled></UserFilled></el-icon>',
      '            <span style="margin-left:6px">{{ username }}</span>',
      '            <el-icon style="margin-left:4px"><ArrowDown></ArrowDown></el-icon>',
      '          </span>',
      '          <template #dropdown>',
      '            <el-dropdown-menu>',
      '              <el-dropdown-item command="logout"><el-icon><SwitchButton></SwitchButton></el-icon> 退出登录</el-dropdown-item>',
      '            </el-dropdown-menu>',
      '          </template>',
      '        </el-dropdown>',
      '      </div>',
      '    </el-header>',
      '    <el-main class="app-main"><router-view></router-view></el-main>',
      '  </el-container>',
      '</el-container>'
    ].join(''),
    data: function () {
      return { collapsed: false, username: localStorage.getItem('hunting_admin_user') || '' };
    },
    computed: {
      currentTitle: function () {
        var m = menus.filter(function (x) { return x.path === this.$route.path; }, this)[0];
        return m ? m.title : '';
      }
    },
    methods: {
      onCommand: function (cmd) {
        if (cmd === 'logout') {
          var self = this;
          ElementPlus.ElMessageBox.confirm('确认退出登录吗？', '提示', { type: 'warning' })
            .then(function () {
              api.clearToken();
              localStorage.removeItem('hunting_admin_user');
              self.$router.replace('/login');
            }).catch(function () {});
        }
      }
    },
    mounted: function () {
      var self = this;
      api.me().then(function (u) {
        if (u && u.username) {
          self.username = u.username;
          localStorage.setItem('hunting_admin_user', u.username);
        }
      }).catch(function () {});
    }
  };

  // ---------- 路由 ----------
  var routes = [
    { path: '/login', component: LoginView },
    {
      path: '/',
      component: LayoutView,
      redirect: '/dashboard',
      children: [
        { path: 'dashboard', component: Views.PageDashboard, meta: { title: '仪表盘' } },
        { path: 'tasks', component: Views.PageTask, meta: { title: '任务管理' } },
        { path: 'accounts', component: Views.PageAccount, meta: { title: '账号管理' } },
        { path: 'channels', component: Views.PageChannel, meta: { title: '渠道管理' } },
        { path: 'edge-nodes', component: Views.PageEdgeNode, meta: { title: '边缘节点' } },
        { path: 'playbooks', component: Views.PagePlayBook, meta: { title: '剧本管理' } },
        { path: 'users', component: Views.PageUser, meta: { title: '用户管理' } },
        { path: 'quartz-jobs', component: Views.PageQuartz, meta: { title: '定时任务' } }
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/dashboard' }
  ];

  var router = VueRouter.createRouter({
    history: VueRouter.createWebHashHistory(),
    routes: routes
  });

  // 未登录跳转登录（401 时 api 层也会触发）
  router.beforeEach(function (to, from, next) {
    var token = api.getToken();
    if (to.path !== '/login' && !token) {
      next({ path: '/login', query: { redirect: to.fullPath } });
    } else if (to.path === '/login' && token) {
      next('/dashboard');
    } else {
      next();
    }
  });

  window.__huntingUnauthorized = function () {
    if (router.currentRoute.value.path !== '/login') {
      ElementPlus.ElMessage.error('登录已过期，请重新登录');
      router.replace('/login');
    }
  };

  // ---------- 创建应用 ----------
  var app = Vue.createApp({ template: '<router-view></router-view>' });

  app.use(ElementPlus, { locale: window.ElementPlusLocaleZhCn });

  // 注册 Element Plus 图标（全局）
  if (window.ElementPlusIconsVue) {
    Object.keys(window.ElementPlusIconsVue).forEach(function (key) {
      app.component(key, window.ElementPlusIconsVue[key]);
    });
  }

  // 全局消息 / 确认
  app.config.globalProperties.$msg = ElementPlus.ElMessage;
  app.config.globalProperties.$confirm = ElementPlus.ElMessageBox.confirm;

  app.use(router);
  app.mount('#app');
})();
