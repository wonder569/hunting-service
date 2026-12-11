/** Groovy 脚本实体：脚本正文通过「编辑脚本」独立弹窗维护。 */
import { Button } from 'antd';
import { statusTag, textCell, truncateCell } from '../ui/renderers.jsx';
import { toast } from '../ui/message.js';
import ScriptContentModal from '../form/ScriptContentModal.jsx';

const { useState } = React;

/** 行内「编辑脚本」按钮的挂载组件（需要局部状态控制弹窗）。 */
function ScriptContentButton(props) {
    const [open, setOpen] = useState(false);
    return (
        <>
            <Button type="link" size="small" onClick={function () { setOpen(true); }}>编辑脚本</Button>
            <ScriptContentModal
                entity={props.entity}
                row={props.row}
                open={open}
                onClose={function () { setOpen(false); }}
                onSaved={function () {
                    setOpen(false);
                    toast('脚本内容已保存', 'success');
                    props.ctx.refresh(true);
                }}
            />
        </>
    );
}

const groovyScriptEntity = {
    key: 'groovy-scripts',
    title: 'Groovy 脚本',
    resource: '/admin/api/groovy-scripts',
    dtUrl: '/admin/api/dt/groovy-scripts',
    actionsWidth: 250,
    formSize: 'lg',
    defaultSort: { field: 'title', order: 'descend' },
    label: function (row) {
        return row && row.title ? row.title : '该脚本';
    },
    columns: [
        { title: '脚本标题', dataIndex: 'title', sorter: true },
        {
            title: '描述', dataIndex: 'description', sorter: true,
            render: function (v) { return truncateCell(v, 40); }
        },
        { title: '版本号', dataIndex: 'version', width: 90, sorter: true, render: textCell },
        {
            title: '激活', dataIndex: 'activated', width: 100, sorter: true,
            render: function (value) {
                return statusTag(value, { Y: '已激活', N: '未激活' });
            }
        },
        {
            title: 'MD5', dataIndex: 'md5', sorter: false,
            render: function (v) { return truncateCell(v, 12); }
        }
    ],
    filters: [
        { name: 'title', label: '脚本标题' },
        { name: 'version', label: '版本号' },
        {
            name: 'activated', label: '激活状态', type: 'select',
            options: [{ value: 'Y', label: '已激活' }, { value: 'N', label: '未激活' }]
        }
    ],
    fields: function () {
        return [
            { name: 'id', type: 'hidden' },
            { name: 'title', label: '脚本标题', required: true },
            { name: 'description', label: '描述', type: 'textarea', col: 12, rows: 2 },
            { name: 'version', label: '版本号', value: '1.0', placeholder: '1.0' },
            {
                name: 'activated', label: '是否激活', type: 'select', value: 'Y',
                options: [{ value: 'Y', label: '是' }, { value: 'N', label: '否' }]
            }
        ];
    },
    defaults: function () {
        return { version: '1.0', activated: 'Y' };
    },
    rowActions: function (row, ctx) {
        return [
            <Button key="edit" type="link" size="small" onClick={function () { ctx.openEdit(row); }}>编辑</Button>,
            <ScriptContentButton key="content" entity={groovyScriptEntity} row={row} ctx={ctx} />,
            <Button key="del" type="link" size="small" danger onClick={function () { ctx.remove(row); }}>删除</Button>
        ];
    }
};

export default groovyScriptEntity;
