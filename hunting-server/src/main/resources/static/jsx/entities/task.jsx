/** 任务实体：列表列、筛选与表单配置。 */
import { statusTag, textCell, truncateCell, progressCell } from '../ui/renderers.jsx';

const taskEntity = {
    key: 'tasks',
    title: '任务',
    resource: '/admin/api/tasks',
    dtUrl: '/admin/api/dt/tasks',
    actionsWidth: 190,
    defaultSort: { field: 'taskId', order: 'descend' },
    label: function (row) {
        return row && row.taskId ? row.taskId : '该任务';
    },
    columns: [
        { title: '任务ID', dataIndex: 'taskId', sorter: true },
        { title: '类型', dataIndex: 'taskType', width: 90, sorter: true, render: textCell },
        { title: '状态', dataIndex: 'taskStatus', width: 110, sorter: true, render: statusTag },
        {
            title: '进度', key: 'progress', width: 150, sorter: false,
            render: function (_, row) { return progressCell(row.foundCount, row.targetCount); }
        },
        { title: '已上传', dataIndex: 'uploadedCount', width: 90, sorter: true, render: textCell },
        { title: 'traceId', dataIndex: 'traceId', sorter: true, render: function (v) { return truncateCell(v, 24); } },
        {
            title: '参数摘要', dataIndex: 'paramsBrief', sorter: false,
            render: function (v) { return truncateCell(v, 32); }
        }
    ],
    filters: [
        { name: 'taskId', label: '任务ID' },
        { name: 'traceId', label: 'traceId' },
        { name: 'taskType', label: '类型' },
        { name: 'taskStatus', label: '状态' }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'taskId', label: '任务ID', required: true },
            { name: 'traceId', label: 'traceId' },
            { name: 'taskType', label: '任务类型', placeholder: 'COLLECT / UPLOAD / CHAT' },
            { name: 'taskStatus', label: '任务状态', placeholder: 'PENDING / RUNNING / SUCCESS' },
            { name: 'targetCount', label: '目标数量', type: 'number', min: 0, value: 0 },
            { name: 'foundCount', label: '已找到', type: 'number', min: 0, value: 0 },
            { name: 'uploadedCount', label: '已上传', type: 'number', min: 0, value: 0 },
            { name: 'idempotencyKey', label: '幂等键' },
            { name: 'paramsPayload', label: '任务参数', type: 'textarea', col: 12, rows: 3 },
            { name: 'resultPayload', label: '任务结果', type: 'textarea', col: 12, rows: 3 }
        ];
    },
    defaults: function () {
        return { targetCount: 0, foundCount: 0, uploadedCount: 0 };
    }
};

export default taskEntity;
