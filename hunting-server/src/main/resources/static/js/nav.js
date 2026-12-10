import $ from 'jquery';
import { url } from './core/context.js';
import { handleError } from './core/http.js';
import { adminModal } from './crud/modal.js';
import { initTables } from './table/datatable.js';

/** 按当前地址高亮侧边栏菜单。 */
export function setActiveMenu() {
    let path = location.pathname;
    if (path === url('/admin') || path === url('/admin/')) {
        path = url('/admin/dashboard');
    }
    $('.admin-sidebar .nav-link').each(function () {
        const linkPath = new URL(this.href, location.origin).pathname;
        $(this).toggleClass('active', linkPath === path);
    });
}

/** 以 X-Partial 请求局部刷新 #page-content。 */
function loadPage(href, pushState) {
    if (adminModal && adminModal.closeAll) {
        adminModal.closeAll();
    }
    $.ajax({
        url: href,
        method: 'GET',
        headers: { 'X-Partial': '1' },
        dataType: 'html'
    }).done(function (html) {
        const $content = $(html);
        if (!$content.length) {
            return;
        }
        // 销毁旧表格，防止游离的 DataTables 实例继续监听 resize 并访问已移除的行
        $('#page-content table[data-dt]').each(function () {
            const api = $(this).data('dtApi');
            if (api) {
                api.destroy();
                $(this).removeData('dtApi');
            }
        });
        $('#page-content').replaceWith($content);
        if (pushState !== false) {
            history.pushState({}, '', href);
        }
        // 更新地址后再计算菜单状态，否则局部导航后仍会高亮旧页面。
        setActiveMenu();
        initTables();
        window.scrollTo(0, 0);
    }).fail(handleError);
}

/** 绑定局部导航与浏览器前进后退。 */
export function initNav() {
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
}
