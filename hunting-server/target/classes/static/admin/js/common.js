/**
 * 公共工具：token 管理、统一 AJAX、消息提示、日期/徽章格式化、登录守卫。
 * context-path 由 Thymeleaf 内联注入 window.__CTX__（如 "/api"）。
 */
var Admin = (function () {
  'use strict';

  var TOKEN_KEY = 'hunting_admin_token';
  var USER_KEY = 'hunting_admin_user';
  var CTX = (window.__CTX__ || '').replace(/\/$/, '');          // 如 /api
  var ADMIN = CTX + '/admin';

  function getToken() { return localStorage.getItem(TOKEN_KEY) || ''; }
  function setToken(t) { localStorage.setItem(TOKEN_KEY, t); }
  function getUser() { return localStorage.getItem(USER_KEY) || ''; }
  function setUser(u) { localStorage.setItem(USER_KEY, u); }
  function clearAuth() { localStorage.removeItem(TOKEN_KEY); localStorage.removeItem(USER_KEY); }

  function apiUrl(path) { return CTX + '/' + String(path || '').replace(/^\//, ''); }
  function adminUrl(path) { return ADMIN + '/' + String(path || '').replace(/^\//, ''); }

  function ajax(opts) {
    var headers = opts.headers || {};
    headers['Content-Type'] = 'application/json';
    var method = opts.method || 'GET';
    if (!/^(GET|HEAD|TRACE|OPTIONS)$/i.test(method)) {
      var csrfToken = document.querySelector('meta[name="_csrf"]');
      var csrfHeader = document.querySelector('meta[name="_csrf_header"]');
      if (csrfToken && csrfHeader) headers[csrfHeader.content] = csrfToken.content;
    }
    return $.ajax({
      url: opts.url,
      method: method,
      headers: headers,
      data: opts.data !== undefined ? JSON.stringify(opts.data) : undefined,
      dataType: 'json'
    }).fail(function (xhr) {
      if (xhr.status === 401) {
        clearAuth();
        if (location.pathname.indexOf('/admin/login') === -1) {
          toast('登录已过期，请重新登录', 'danger');
          setTimeout(function () {
            location.href = adminUrl('login?redirect=' + encodeURIComponent(location.pathname + location.search));
          }, 800);
        }
      }
    });
  }

  function toast(msg, type) {
    type = type || 'success';
    var colors = { success: '#67c23a', danger: '#f56c6c', warning: '#e6a23c', info: '#909399' };
    var $c = $('.toast-container');
    if (!$c.length) $c = $('<div class="toast-container"></div>').appendTo('body');
    var $t = $('<div style="background:' + (colors[type] || colors.info) + ';color:#fff;padding:10px 16px;border-radius:4px;margin-bottom:8px;box-shadow:0 2px 8px rgba(0,0,0,.15);min-width:200px"></div>').text(msg);
    $c.append($t);
    setTimeout(function () { $t.fadeOut(200, function () { $t.remove(); }); }, 2200);
  }

  function confirmMsg(msg, onOk) { if (window.confirm(msg)) onOk && onOk(); }

  function formatDate(v) {
    if (!v) return '';
    var d = new Date(v);
    if (isNaN(d.getTime())) return String(v);
    var p = function (n) { return n < 10 ? '0' + n : '' + n; };
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds());
  }

  function badgeClass(status) {
    if (status === undefined || status === null || status === '') return '';
    if (status === true) return 'badge-SUCCESS';
    if (status === false) return 'badge-FAILED';
    var s = String(status).toUpperCase();
    if (/PENDING|WAIT/.test(s)) return 'badge-PENDING';
    if (/SUCCESS|COMPLETED|NORMAL|ACTIVE/.test(s)) return 'badge-SUCCESS';
    if (/FAIL|ERROR|EXCEPTION/.test(s)) return 'badge-FAILED';
    if (/CANCEL|PAUSE|STOP|DISABLE/.test(s)) return 'badge-CANCELLED';
    return 'badge-RUNNING';
  }

  function requireLogin() {
    if (!getToken() && location.pathname.indexOf('/admin/login') === -1) {
      location.href = adminUrl('login?redirect=' + encodeURIComponent(location.pathname + location.search));
      return false;
    }
    return true;
  }

  function logout() {
    clearAuth();
    ajax({ url: apiUrl('logout'), method: 'POST' })
      .always(function () { location.href = adminUrl('login'); });
  }

  return {
    getToken: getToken, setToken: setToken, getUser: getUser, setUser: setUser, clearAuth: clearAuth,
    apiUrl: apiUrl, adminUrl: adminUrl, ajax: ajax, toast: toast, confirm: confirmMsg,
    formatDate: formatDate, badgeClass: badgeClass, requireLogin: requireLogin, logout: logout
  };
})();
