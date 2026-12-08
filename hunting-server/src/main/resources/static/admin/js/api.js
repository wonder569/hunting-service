/**
 * 前端 API 封装（纯静态，基于 fetch + 全局变量）
 * 资源地址：相对当前 context-path 自动推断（页面位于 /<context>/admin/ 下）
 */
(function (global) {
  'use strict';

  // 从 /api/admin/... 推断出 context-path（如 /api），兼容 context-path 为空的情况
  var API_BASE = (function () {
    var m = location.pathname.match(/^(\/[^/]+)\/admin/);
    return m ? m[1] : '';
  })();

  var TOKEN_KEY = 'hunting_admin_token';

  function getToken() {
    return localStorage.getItem(TOKEN_KEY) || '';
  }
  function setToken(t) {
    localStorage.setItem(TOKEN_KEY, t);
  }
  function clearToken() {
    localStorage.removeItem(TOKEN_KEY);
  }

  function request(path, options) {
    options = options || {};
    var headers = Object.assign({ 'Content-Type': 'application/json' }, options.headers || {});
    var token = getToken();
    if (token) {
      headers['Authorization'] = 'Bearer ' + token;
    }
    return fetch(API_BASE + path, Object.assign({}, options, { headers: headers }))
      .then(function (res) {
        return res.text().then(function (text) {
          var data = null;
          if (text) {
            try { data = JSON.parse(text); } catch (e) { data = text; }
          }
          return { res: res, data: data };
        });
      })
      .then(function (r) {
        var res = r.res, data = r.data;
        if (res.status === 401) {
          clearToken();
          if (global.__huntingUnauthorized) global.__huntingUnauthorized();
          var err401 = new Error((data && data.message) || '未登录或登录已过期');
          err401.status = 401;
          throw err401;
        }
        if (!res.ok) {
          var err = new Error((data && data.message) || ('请求失败 (' + res.status + ')'));
          err.status = res.status;
          err.data = data;
          throw err;
        }
        return data;
      });
  }

  function buildQuery(params) {
    var usp = new URLSearchParams();
    Object.keys(params || {}).forEach(function (k) {
      if (params[k] !== undefined && params[k] !== null && params[k] !== '') {
        usp.append(k, params[k]);
      }
    });
    var qs = usp.toString();
    return qs ? ('?' + qs) : '';
  }

  var api = {
    API_BASE: API_BASE,
    getToken: getToken,
    setToken: setToken,
    clearToken: clearToken,

    login: function (username, password) {
      return request('/login', { method: 'POST', body: JSON.stringify({ username: username, password: password }) });
    },
    me: function () {
      return request('/auth/me');
    },

    // ---- 通用 CRUD（PageResponse: { items, total, page, pageSize }）----
    list: function (resource, params) {
      return request(resource + buildQuery(params));
    },
    get: function (resource, id) {
      return request(resource + '/' + id);
    },
    create: function (resource, body) {
      return request(resource, { method: 'POST', body: JSON.stringify(body) });
    },
    update: function (resource, id, body) {
      return request(resource + '/' + id, { method: 'PUT', body: JSON.stringify(body) });
    },
    remove: function (resource, id) {
      return request(resource + '/' + id, { method: 'DELETE' });
    },

    // ---- Quartz 定时任务 ----
    quartzList: function () {
      return request('/quartz/jobs');
    },
    quartzCreate: function (body) {
      return request('/quartz/jobs', { method: 'POST', body: JSON.stringify(body) });
    },
    quartzUpdate: function (group, name, body) {
      return request('/quartz/jobs/' + encodeURIComponent(group) + '/' + encodeURIComponent(name), { method: 'PUT', body: JSON.stringify(body) });
    },
    quartzPause: function (group, name) {
      return request('/quartz/jobs/' + encodeURIComponent(group) + '/' + encodeURIComponent(name) + '/pause', { method: 'POST' });
    },
    quartzResume: function (group, name) {
      return request('/quartz/jobs/' + encodeURIComponent(group) + '/' + encodeURIComponent(name) + '/resume', { method: 'POST' });
    },
    quartzTrigger: function (group, name) {
      return request('/quartz/jobs/' + encodeURIComponent(group) + '/' + encodeURIComponent(name) + '/trigger', { method: 'POST' });
    },
    quartzDelete: function (group, name) {
      return request('/quartz/jobs/' + encodeURIComponent(group) + '/' + encodeURIComponent(name), { method: 'DELETE' });
    }
  };

  global.HuntingApi = api;
})(window);
