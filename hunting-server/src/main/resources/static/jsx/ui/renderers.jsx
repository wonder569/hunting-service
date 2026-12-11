/**
 * 列表展示渲染器：把后端字段值渲染成 antd 组件。
 * 与旧 DataTables 渲染器一一对应（text/truncate/link/badge/bool/avatar/progress/resume）。
 */
import { Tag, Tooltip, Typography, Avatar, Progress } from 'antd';

const { Text } = Typography;

/** 状态 -> antd Tag color（沿用旧 badgeClass 的匹配规则）。 */
export function statusColor(value) {
    if (value === true) {
        return 'success';
    }
    if (value === false) {
        return 'default';
    }
    const s = String(value == null ? '' : value).toUpperCase();
    if (/PENDING|WAIT|DRAFT/.test(s)) {
        return 'warning';
    }
    if (/SUCCESS|COMPLETED|NORMAL|ACTIVE|PUBLISHED|RUNNING/.test(s)) {
        return 'success';
    }
    if (/FAIL|ERROR|EXCEPTION|REJECT/.test(s)) {
        return 'error';
    }
    if (/CANCEL|PAUSE|STOP|DISABLE/.test(s)) {
        return 'default';
    }
    return 'processing';
}

const FALLBACK = <Text type="secondary">-</Text>;

export function textCell(value) {
    if (value === null || value === undefined || value === '') {
        return FALLBACK;
    }
    return String(value);
}

export function statusTag(value, labelMap) {
    if (value === null || value === undefined || value === '') {
        return FALLBACK;
    }
    const label = (labelMap && labelMap[String(value)]) || String(value);
    return <Tag color={statusColor(value)}>{label}</Tag>;
}

export function boolTag(value, labelMap) {
    const key = String(value === true || value === 'true');
    const label = (labelMap && labelMap[key]) || (value === true || value === 'true' ? '是' : '否');
    return <Tag color={statusColor(value === true || value === 'true')}>{label}</Tag>;
}

export function linkCell(value) {
    if (!value) {
        return FALLBACK;
    }
    const href = String(value);
    return <a href={href} target="_blank" rel="noopener">{href.replace(/^https?:\/\//, '')}</a>;
}

export function truncateCell(value, maxlen) {
    if (value === null || value === undefined || value === '') {
        return FALLBACK;
    }
    const text = String(value);
    if (text.length <= (maxlen || 60)) {
        return text;
    }
    return <Tooltip title={text}><span>{text.substring(0, maxlen || 60)}…</span></Tooltip>;
}

export function avatarCell(value) {
    const name = value === null || value === undefined ? '' : String(value);
    return (
        <div className="app-avatar-cell">
            <Avatar size="small" style={{ background: '#4f46e5' }}>
                {name ? name.substring(0, 1).toUpperCase() : '?'}
            </Avatar>
            <Text strong>{name}</Text>
        </div>
    );
}

export function progressCell(done, total) {
    const doneNum = Number(done || 0);
    const totalNum = Number(total || 0);
    const percent = totalNum > 0 ? Math.min(100, Math.round(doneNum * 100 / totalNum)) : 0;
    return (
        <div className="app-progress-cell">
            <Progress percent={percent} size="small" showInfo={false} />
            <Text type="secondary" className="app-progress-text">{doneNum} / {totalNum}</Text>
        </div>
    );
}

export function resumeTag(value) {
    return Number(value || 0) > 0
        ? <Tag color="success">已抓取</Tag>
        : <Tag>无</Tag>;
}
