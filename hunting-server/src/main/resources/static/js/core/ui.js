import $ from 'jquery';

const TOAST_COLORS = {
    success: '#67c23a',
    danger: '#f56c6c',
    warning: '#e6a23c',
    info: '#909399'
};

/** 右下角轻提示。 */
export function toast(message, type) {
    let $container = $('#toast-container');
    if (!$container.length) {
        $container = $('<div id="toast-container" class="toast-container"></div>').appendTo('body');
    }
    const $item = $('<div class="admin-toast"></div>')
        .text(message)
        .css('background', TOAST_COLORS[type] || TOAST_COLORS.info);
    $container.append($item);
    setTimeout(function () {
        $item.fadeOut(200, function () {
            $item.remove();
        });
    }, 2200);
}

/** 按状态值匹配徽标样式。 */
export function badgeClass(value) {
    if (value === true) {
        return 'badge-SUCCESS';
    }
    if (value === false) {
        return 'badge-CANCELLED';
    }
    const s = String(value || '').toUpperCase();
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
