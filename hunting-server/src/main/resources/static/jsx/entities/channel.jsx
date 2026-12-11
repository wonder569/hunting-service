/** 渠道实体。 */
import { statusTag, linkCell, textCell, truncateCell } from '../ui/renderers.jsx';

const channelEntity = {
    key: 'channels',
    title: '渠道',
    resource: '/admin/api/channels',
    dtUrl: '/admin/api/dt/channels',
    actionsWidth: 190,
    defaultSort: { field: 'weight', order: 'descend' },
    label: function (row) {
        return row && row.channelName ? row.channelName : '该渠道';
    },
    columns: [
        { title: '渠道名称', dataIndex: 'channelName', sorter: true },
        { title: '渠道地址', dataIndex: 'channelUrl', sorter: true, render: linkCell },
        { title: '登录方式', dataIndex: 'loginType', width: 110, sorter: true, render: statusTag },
        { title: '权重', dataIndex: 'weight', width: 80, sorter: true, render: textCell },
        {
            title: '描述', dataIndex: 'channelDesc', sorter: true,
            render: function (v) { return truncateCell(v, 40); }
        }
    ],
    filters: [
        { name: 'channelName', label: '渠道名称' },
        { name: 'channelUrl', label: '渠道地址' },
        { name: 'loginType', label: '登录方式' },
        { name: 'weight', label: '权重', type: 'number' }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'channelName', label: '渠道名称', required: true },
            { name: 'channelUrl', label: '渠道地址', type: 'url', placeholder: 'https://' },
            { name: 'loginType', label: '登录方式', placeholder: 'PASSWORD / QR_CODE' },
            { name: 'weight', label: '权重', type: 'number', min: 0, value: 5 },
            { name: 'channelDesc', label: '描述', type: 'textarea', col: 12, rows: 2 }
        ];
    },
    defaults: function () {
        return { weight: 5 };
    }
};

export default channelEntity;
