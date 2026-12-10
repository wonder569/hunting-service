/** 任务实体：新增 / 编辑表单配置。 */
export const taskEntity = {
    title: '任务',
    label: function (row) {
        return row && row.taskId ? row.taskId : '该任务';
    },
    fields: function (done) {
        done([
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
        ]);
    },
    defaults: function () {
        return { targetCount: 0, foundCount: 0, uploadedCount: 0 };
    }
};
