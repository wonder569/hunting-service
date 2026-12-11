/** 候选人实体。 */
import { statusTag, textCell, linkCell, truncateCell, boolTag, resumeTag } from '../ui/renderers.jsx';

const candidateEntity = {
    key: 'candidates',
    title: '候选人',
    resource: '/admin/api/candidates',
    dtUrl: '/admin/api/dt/candidates',
    actionsWidth: 190,
    defaultSort: { field: 'candidateName', order: 'ascend' },
    label: function (row) {
        return row && row.candidateName ? row.candidateName : '该候选人';
    },
    columns: [
        { title: '姓名', dataIndex: 'candidateName', width: 110, sorter: true },
        { title: '职位', dataIndex: 'candidateJob', render: textCell },
        { title: '来源', dataIndex: 'candidateSource', width: 100, sorter: true, render: textCell },
        { title: '沟通状态', dataIndex: 'candidateChatStatus', width: 120, sorter: true, render: statusTag },
        { title: '联系方式', dataIndex: 'candidateContact', width: 130, render: textCell },
        {
            title: '入库', dataIndex: 'candidateIsUploaded', width: 100, sorter: true,
            render: function (value) { return boolTag(value, { true: '已入库', false: '未入库' }); }
        },
        { title: '简历', dataIndex: 'resumeLength', width: 90, sorter: false, render: resumeTag },
        { title: '链接', dataIndex: 'candidateOnlineLink', width: 80, sorter: false, render: linkCell }
    ],
    filters: [
        { name: 'candidateName', label: '姓名' },
        { name: 'candidateJob', label: '职位' },
        { name: 'candidateSource', label: '来源' },
        { name: 'candidateChatStatus', label: '沟通状态' },
        {
            name: 'candidateIsUploaded', label: '入库', type: 'select',
            options: [{ value: 'true', label: '已入库' }, { value: 'false', label: '未入库' }]
        }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'candidateName', label: '姓名', required: true },
            { name: 'candidateJob', label: '职位' },
            { name: 'candidateSource', label: '来源渠道' },
            { name: 'candidateChatStatus', label: '沟通状态', placeholder: '已沟通 / 未回复' },
            { name: 'candidateContact', label: '联系方式' },
            { name: 'candidateLastChatTime', label: '最近沟通时间', placeholder: '2026-12-09 10:00:00' },
            { name: 'candidateOnlineLink', label: '在线链接', type: 'url', placeholder: 'https://' },
            { name: 'candidateIsUploaded', label: '已入库', type: 'checkbox' },
            { name: 'candidateDescription', label: '候选人描述', type: 'textarea', col: 12, rows: 2 },
            { name: 'candidateResume', label: '简历正文', type: 'textarea', col: 12, rows: 4 }
        ];
    },
    defaults: function () {
        return { candidateIsUploaded: false };
    }
};

export default candidateEntity;
