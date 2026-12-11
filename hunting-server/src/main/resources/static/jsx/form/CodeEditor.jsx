/**
 * 轻量 Groovy 代码编辑器（纯前端实现，离线可用）。
 * textarea 负责编辑与滚动，背后 pre 负责语法高亮，左侧 gutter 显示行号。
 * 快捷键：Tab 缩进 / Shift+Tab 反缩进 / Enter 自动缩进 / Ctrl+/ 行注释 / Ctrl+S 提交。
 */
const KEYWORDS = new Set([
    'as', 'assert', 'break', 'case', 'catch', 'class', 'closure', 'continue', 'def', 'default',
    'do', 'else', 'enum', 'extends', 'false', 'finally', 'for', 'if', 'implements', 'import',
    'in', 'instanceof', 'interface', 'new', 'null', 'package', 'return', 'super', 'switch',
    'this', 'throw', 'throws', 'trait', 'true', 'try', 'while'
]);

const TOKEN = /("""[\s\S]*?"""|'''[\s\S]*?'''|\/\*[\s\S]*?\*\/|\/\/[^\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|@[A-Za-z_]\w*|\b\d[\d_]*(?:\.\d+)?\b|\b[A-Za-z_]\w*\b)/g;

const { useRef, useMemo } = React;

function escapeHtml(text) {
    return String(text)
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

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
    const result = [];
    for (let i = 1; i <= count; i++) {
        result.push(String(i));
    }
    return result.join('\n');
}

function lineRange(textarea) {
    const value = textarea.value;
    const start = value.lastIndexOf('\n', textarea.selectionStart - 1) + 1;
    let end = value.indexOf('\n', textarea.selectionEnd);
    if (end === -1) {
        end = value.length;
    }
    return { value: value, start: start, end: end };
}

function indentSelection(textarea, direction, onChange) {
    const range = lineRange(textarea);
    const lines = range.value.slice(range.start, range.end).split('\n');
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
    textarea.setRangeText(lines.join('\n'), range.start, range.end, 'select');
    onChange(textarea.value);
}

function toggleComment(textarea, onChange) {
    const range = lineRange(textarea);
    const lines = range.value.slice(range.start, range.end).split('\n');
    const allCommented = lines.every(function (line) {
        return line.trim() === '' || line.trimStart().startsWith('//');
    });
    lines.forEach(function (line, index) {
        lines[index] = allCommented
            ? line.replace(/^(\s*)\/\/ ?/, '$1')
            : line.replace(/^(\s*)/, '$1// ');
    });
    textarea.setRangeText(lines.join('\n'), range.start, range.end, 'select');
    onChange(textarea.value);
}

export default function CodeEditor(props) {
    const { value, onChange, rows, placeholder, onSubmit } = props;
    const taRef = useRef(null);
    const preRef = useRef(null);
    const gutterRef = useRef(null);

    const html = useMemo(function () {
        return highlight(value || '');
    }, [value]);
    const gutter = useMemo(function () {
        return lineNumbers(value || '');
    }, [value]);

    const emit = function (next) {
        if (onChange) {
            onChange(next);
        }
    };

    const syncScroll = function () {
        const ta = taRef.current;
        if (!ta) {
            return;
        }
        if (preRef.current) {
            preRef.current.scrollTop = ta.scrollTop;
            preRef.current.scrollLeft = ta.scrollLeft;
        }
        if (gutterRef.current) {
            gutterRef.current.scrollTop = ta.scrollTop;
        }
    };

    const onKeyDown = function (event) {
        const ta = taRef.current;
        if (!ta) {
            return;
        }
        if (event.key === 'Tab') {
            event.preventDefault();
            indentSelection(ta, event.shiftKey ? -1 : 1, emit);
            return;
        }
        if (event.key === 'Enter') {
            event.preventDefault();
            const before = ta.value.slice(0, ta.selectionStart);
            const line = before.slice(before.lastIndexOf('\n') + 1);
            const indent = line.match(/^\s*/)[0];
            const extra = /[{\[(]\s*$/.test(line) ? '    ' : '';
            ta.setRangeText('\n' + indent + extra, ta.selectionStart, ta.selectionEnd, 'end');
            emit(ta.value);
            return;
        }
        if ((event.ctrlKey || event.metaKey) && event.key === '/') {
            event.preventDefault();
            toggleComment(ta, emit);
            return;
        }
        if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
            event.preventDefault();
            if (onSubmit) {
                onSubmit();
            }
        }
    };

    return (
        <div className="code-editor">
            <div className="code-editor-gutter" ref={gutterRef} aria-hidden="true">{gutter}</div>
            <div className="code-editor-body">
                <pre className="code-editor-highlight" ref={preRef} aria-hidden="true">
                    <code dangerouslySetInnerHTML={{ __html: html }} />
                </pre>
                <textarea
                    ref={taRef}
                    className="code-editor-input"
                    rows={rows || 14}
                    spellCheck={false}
                    autoCapitalize="off"
                    autoComplete="off"
                    placeholder={placeholder}
                    value={value || ''}
                    onChange={function (event) { emit(event.target.value); }}
                    onScroll={syncScroll}
                    onKeyDown={onKeyDown}
                />
            </div>
        </div>
    );
}
