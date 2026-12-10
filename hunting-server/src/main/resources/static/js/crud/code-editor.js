import $ from 'jquery';
import { escapeHtml } from '../core/html.js';

/**
 * 轻量 Groovy 代码编辑器：文本域负责编辑，背后 pre 负责语法高亮，左侧 gutter 显示行号。
 * 不依赖外部 CDN，离线可用。
 */
const KEYWORDS = new Set([
    'as', 'assert', 'break', 'case', 'catch', 'class', 'closure', 'continue', 'def', 'default',
    'do', 'else', 'enum', 'extends', 'false', 'finally', 'for', 'if', 'implements', 'import',
    'in', 'instanceof', 'interface', 'new', 'null', 'package', 'return', 'super', 'switch',
    'this', 'throw', 'throws', 'trait', 'true', 'try', 'while'
]);

const TOKEN = /("""[\s\S]*?"""|'''[\s\S]*?'''|\/\*[\s\S]*?\*\/|\/\/[^\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|@[A-Za-z_]\w*|\b\d[\d_]*(?:\.\d+)?\b|\b[A-Za-z_]\w*\b)/g;

function tokenClass(token) {
    if (token.startsWith('//') || token.startsWith('/*')) {
        return 'tok-comment';
    }
    if (/^['"]/.test(token)) {
        return 'tok-string';
    }
    if (token.startsWith('@')) {
        return 'tok-annotation';
    }
    if (/^\d/.test(token)) {
        return 'tok-number';
    }
    if (KEYWORDS.has(token)) {
        return 'tok-keyword';
    }
    return '';
}

function highlight(code) {
    let html = '';
    let last = 0;
    let match;
    TOKEN.lastIndex = 0;
    while ((match = TOKEN.exec(code)) !== null) {
        html += escapeHtml(code.slice(last, match.index));
        const token = match[0];
        const cls = tokenClass(token);
        html += cls
            ? '<span class="' + cls + '">' + escapeHtml(token) + '</span>'
            : escapeHtml(token);
        last = match.index + token.length;
    }
    // 追加换行保证最后一行也有高度
    return html + escapeHtml(code.slice(last)) + '\n';
}

function lineNumbers(code) {
    const count = code.split('\n').length;
    return Array.from({ length: count }, function (_, index) {
        return String(index + 1);
    }).join('\n');
}

function insertText(textarea, text) {
    textarea.setRangeText(text, textarea.selectionStart, textarea.selectionEnd, 'end');
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
}

function indentSelection(textarea, direction) {
    const value = textarea.value;
    const start = value.lastIndexOf('\n', textarea.selectionStart - 1) + 1;
    let end = value.indexOf('\n', textarea.selectionEnd);
    if (end === -1) {
        end = value.length;
    }
    const lines = value.slice(start, end).split('\n');
    if (direction > 0) {
        lines.forEach(function (line, index) {
            lines[index] = '    ' + line;
        });
    } else {
        lines.forEach(function (line, index) {
            const matched = line.match(/^ {1,4}/);
            lines[index] = matched ? line.slice(matched[0].length) : line;
        });
    }
    textarea.setRangeText(lines.join('\n'), start, end, 'select');
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
}

function toggleComment(textarea) {
    const value = textarea.value;
    const start = value.lastIndexOf('\n', textarea.selectionStart - 1) + 1;
    let end = value.indexOf('\n', textarea.selectionEnd);
    if (end === -1) {
        end = value.length;
    }
    const lines = value.slice(start, end).split('\n');
    const allCommented = lines.every(function (line) {
        return line.trim() === '' || line.trimStart().startsWith('//');
    });
    lines.forEach(function (line, index) {
        lines[index] = allCommented
            ? line.replace(/^(\s*)\/\/ ?/, '$1')
            : line.replace(/^(\s*)/, '$1// ');
    });
    textarea.setRangeText(lines.join('\n'), start, end, 'select');
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
}

function bindKeys(textarea) {
    textarea.addEventListener('keydown', function (event) {
        if (event.key === 'Tab') {
            event.preventDefault();
            indentSelection(textarea, event.shiftKey ? -1 : 1);
            return;
        }
        if (event.key === 'Enter') {
            event.preventDefault();
            const before = textarea.value.slice(0, textarea.selectionStart);
            const line = before.slice(before.lastIndexOf('\n') + 1);
            const indent = line.match(/^\s*/)[0];
            const extra = /[{\[(]\s*$/.test(line) ? '    ' : '';
            insertText(textarea, '\n' + indent + extra);
            return;
        }
        if ((event.ctrlKey || event.metaKey) && event.key === '/') {
            event.preventDefault();
            toggleComment(textarea);
            return;
        }
        if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
            event.preventDefault();
            $(textarea).closest('form').trigger('submit');
        }
    });
}

/** 初始化容器内所有 [data-code-editor]。重复调用不会重复构建。 */
export function initCodeEditors(root) {
    $(root).find('[data-code-editor]').each(function () {
        const $wrapper = $(this);
        if ($wrapper.data('codeEditorReady')) {
            return;
        }
        const textarea = $wrapper.find('textarea').first()[0];
        if (!textarea) {
            return;
        }
        const $gutter = $('<div class="code-editor-gutter" aria-hidden="true"></div>');
        const $body = $('<div class="code-editor-body"></div>');
        const $highlight = $('<pre class="code-editor-highlight" aria-hidden="true"><code></code></pre>');

        $wrapper.addClass('code-editor').append($gutter, $body);
        $(textarea).addClass('code-editor-input').prependTo($body);
        $highlight.prependTo($body);

        const render = function () {
            const code = textarea.value;
            $highlight.children('code').html(highlight(code));
            $gutter.text(lineNumbers(code));
        };
        const syncScroll = function () {
            $highlight[0].scrollTop = textarea.scrollTop;
            $highlight[0].scrollLeft = textarea.scrollLeft;
            $gutter[0].scrollTop = textarea.scrollTop;
        };

        textarea.addEventListener('input', render);
        textarea.addEventListener('scroll', syncScroll);
        bindKeys(textarea);
        $wrapper.data('codeEditorReady', true);
        render();
    });
}
