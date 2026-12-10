/** 候选人实体：新增 / 编辑表单配置。 */
export const candidateEntity = {
    title: '候选人',
    label: function (row) {
        return row && row.candidateName ? row.candidateName : '该候选人';
    },
    fields: function (done) {
        done([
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
        ]);
    },
    defaults: function () {
        return { candidateIsUploaded: false };
    }
};
