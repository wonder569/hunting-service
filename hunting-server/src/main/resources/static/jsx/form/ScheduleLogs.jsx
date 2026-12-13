/**
 * 定时任务执行日志（modal.info 内容组件）：分页展示 Quartz 执行记录。
 * 使用 App 上下文的 modal.info 打开（footer: null），分页由本组件自管。
 */
import { Button, Empty, Space, Spin } from 'antd';
import { apiFetch, errorText } from '../core/http.js';
import { toast } from '../ui/message.js';

const { useState, useEffect, useCallback } = React;

function logBlock(log) {
    const lines = [
        '#' + log.id + ' ' + (log.status || '') + ' / ' + (log.triggerType || ''),
        '开始: ' + (log.startedAt || '-') + '；耗时: ' + (log.durationMs == null ? '运行中' : log.durationMs + 'ms')
    ];
    if (log.output) {
        lines.push(log.output);
    }
    if (log.errorMessage) {
        lines.push('错误: ' + log.errorMessage);
    }
    return lines.join('\n');
}

export default function ScheduleLogs(props) {
    const [page, setPage] = useState(0);
    const [result, setResult] = useState(null);
    const [loading, setLoading] = useState(false);

    const load = useCallback(async function (targetPage) {
        setLoading(true);
        try {
            const data = await apiFetch('/admin/api/scheduled-tasks/' + props.id + '/logs?page=' + targetPage);
            setResult(data);
        } catch (error) {
            toast(errorText(error), 'error');
        }
        setLoading(false);
    }, [props.id]);

    useEffect(function () {
        load(page);
    }, [load, page]);

    if (loading && !result) {
        return <div style={{ padding: '48px 0', textAlign: 'center' }}><Spin /></div>;
    }
    const rows = (result && result.data) || [];
    const totalPages = result ? Math.max(1, result.totalPages) : 1;
    return (
        <div>
            <Spin spinning={loading}>
                {rows.length === 0
                    ? <Empty description="暂无执行记录" />
                    : rows.map(function (log) {
                        return <pre key={log.id} className="app-log-block">{logBlock(log)}</pre>;
                    })}
            </Spin>
            <div style={{ marginTop: 12, textAlign: 'right' }}>
                <Space>
                    <span style={{ color: '#999' }}>第 {((result && result.page) || 0) + 1} / {totalPages} 页</span>
                    <Button size="small" disabled={page === 0} onClick={function () { setPage(page - 1); }}>上一页</Button>
                    <Button
                        size="small"
                        disabled={(result ? result.page : 0) + 1 >= totalPages}
                        onClick={function () { setPage(page + 1); }}
                    >
                        下一页
                    </Button>
                </Space>
            </div>
        </div>
    );
}
