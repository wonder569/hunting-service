import $ from 'jquery';
import { ajaxJson, handleError } from '../core/http.js';
import { toast } from '../core/ui.js';
import { adminModal } from './modal.js';
import { reloadCardTable } from '../table/datatable.js';

function showLogs(id, page = 0) {
    ajaxJson('/admin/api/scheduled-tasks/' + id + '/logs?page=' + page, 'GET').done(result => {
        const text = result.data.map(log => [
            '#' + log.id + ' ' + log.status + ' / ' + log.triggerType,
            '开始: ' + log.startedAt + '；耗时: ' + (log.durationMs == null ? '运行中' : log.durationMs + 'ms'),
            log.output || '', log.errorMessage || ''
        ].join('\n')).join('\n\n--------------------\n\n') || '暂无执行记录';
        adminModal.open({
            title: '执行日志（第 ' + (result.page + 1) + ' / ' + Math.max(1, result.totalPages) + ' 页）', size: 'xl',
            fields: [{ name: 'output', label: '最近执行记录（再次打开可刷新）', type: 'textarea', rows: 20, col: 12 }],
            data: { output: text }, submitText: result.page + 1 < result.totalPages ? '下一页' : '关闭',
            onSubmit: () => $.Deferred().resolve().promise(),
            onSuccess: () => { if (result.page + 1 < result.totalPages) showLogs(id, result.page + 1); }
        });
    }).fail(handleError);
}
export function initScheduledTasks() {
    $(document).on('click', '[data-schedule-action]', function () {
        const element = this;
        const id = $(this).attr('data-id');
        const action = $(this).attr('data-schedule-action');
        if (action === 'logs') { showLogs(id); return; }
        adminModal.confirm({
            title: action === 'run' ? '立即执行' : '切换启停状态',
            message: action === 'run' ? '确认执行当前数据库脚本？即使任务已停用也会执行一次。' : '确认切换任务启停？不会中断已经运行的脚本。',
            onConfirm: () => ajaxJson('/admin/api/scheduled-tasks/' + id + '/' + action, 'POST'),
            onError: handleError,
            onSuccess: () => { toast(action === 'run' ? '已加入执行队列，请查看日志' : '状态已更新', 'success'); reloadCardTable(element, false); }
        });
    });
}
