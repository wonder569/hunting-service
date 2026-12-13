/**
 * 中后台前端入口（原生 ESM + importmap）。
 *
 * 依赖约定：
 *  - jquery 由 layout.html 的 importmap 指向 jquery.module.min.js（jQuery 4.x ESM 构建）。
 *  - datatables.net / datatables.net-bs5 指向 DataTables 3.x 自带的 .mjs。
 *
 * jQuery 4 的 ESM 构建不会自动挂载 window，而 DataTables 在模块求值时读取
 * window.jQuery 来注册插件，因此必须先赋值全局，再动态导入 bootstrap5 集成。
 */
import $ from 'jquery';
import { initHttp } from './core/http.js';
import { setActiveMenu, initNav } from './nav.js';
import { initTables, initFilterForms } from './table/datatable.js';
import { initCrudActions } from './crud/form.js';
import { initUserToggle } from './crud/user-toggle.js';
import { initScheduledTasks } from './crud/scheduled-task.js';
import { initGroovyScriptContent } from './crud/groovy-script-content.js';

window.jQuery = window.$ = $;

await import('datatables.net-bs5');

initHttp();
initFilterForms();
initCrudActions();
initUserToggle();
initGroovyScriptContent();
initScheduledTasks();
initNav();

$(function () {
    setActiveMenu();
    initTables();
});
