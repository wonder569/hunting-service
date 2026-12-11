/**
 * 实体列表页通用组件：筛选工具栏 + 新增按钮 + 服务端分页 antd Table + 行操作列。
 * 实体差异全部来自 entity 配置（columns/filters/fields/rowActions）。
 */
import { Button, Card, Form, Input, InputNumber, Select, Space, Table } from 'antd';
import { useDataTable } from './useDataTable.js';
import { apiJson, errorText } from '../core/http.js';
import { toast, confirmDialog } from '../ui/message.js';
import EntityForm from '../form/EntityForm.jsx';

const { useState, useCallback, useMemo } = React;

/** 行操作列按钮组（编辑 / 删除 / 实体自定义）。 */
function buildActionColumn(entity, ctx) {
    return {
        title: '操作',
        key: 'actions',
        dataIndex: 'actions',
        fixed: 'left',
        width: entity.actionsWidth || 190,
        sorter: false,
        render: function (_, row) {
            const actions = [];
            if (entity.rowActions) {
                actions.push.apply(actions, entity.rowActions(row, ctx));
            } else {
                actions.push(
                    <Button key="edit" type="link" size="small" onClick={function () { ctx.openEdit(row); }}>编辑</Button>,
                    <Button key="del" type="link" size="small" danger onClick={function () { ctx.remove(row); }}>删除</Button>
                );
            }
            return <Space size={0}>{actions}</Space>;
        }
    };
}

/** 筛选控件。 */
function FilterInput(filter) {
    if (filter.type === 'select') {
        return (
            <Select
                style={{ width: 140 }}
                placeholder={filter.label}
                allowClear
                options={filter.options || []}
            />
        );
    }
    if (filter.type === 'number') {
        return <InputNumber style={{ width: 140 }} placeholder={filter.label} />;
    }
    return <Input style={{ width: 150 }} placeholder={filter.label} allowClear autoComplete="off" />;
}

export default function EntityTable(props) {
    const entity = props.entity;
    const dt = useDataTable(entity);
    const [form] = Form.useForm();
    const { modal } = antd.App.useApp();
    const [editing, setEditing] = useState(null); // null=关闭 / {id} 新建为 {id:null}

    const openEdit = useCallback(function (row) {
        setEditing({ id: row ? row.id : null });
    }, []);

    const remove = useCallback(async function (row) {
        const label = entity.label ? entity.label(row) : '#' + (row && row.id);
        confirmDialog({
            title: '删除确认',
            content: '确认删除「' + label + '」吗？删除后不可恢复。',
            okText: '确认删除',
            okButtonProps: { danger: true },
            onOk: async function () {
                try {
                    await apiJson(entity.resource + '/' + row.id, 'DELETE');
                    toast('删除' + entity.title + '成功', 'success');
                    dt.refresh(true);
                } catch (error) {
                    toast(errorText(error), 'error');
                }
            }
        });
    }, [entity, dt]);

    const ctx = {
        openEdit: openEdit,
        remove: remove,
        refresh: dt.refresh,
        modal: modal
    };

    const columns = useMemo(function () {
        const base = entity.columns.map(function (column) {
            const clone = Object.assign({}, column);
            // 受控排序：仅在当前排序列上展示方向
            if (clone.sorter) {
                clone.sortOrder = dt.sorter && dt.sorter.field === clone.dataIndex ? dt.sorter.order : null;
            }
            return clone;
        });
        return [buildActionColumn(entity, ctx)].concat(base);
    }, [entity, dt.sorter]);

    // 用户启停等自定义行操作需要刷新表格：通过 ctx.refresh
    return (
        <Card
            bordered={false}
            title={
                <div className="app-toolbar">
                    <Button type="primary" onClick={function () { openEdit(null); }}>新增</Button>
                    <Form
                        form={form}
                        layout="inline"
                        className="app-filter-form"
                        onFinish={function (values) {
                            const clean = {};
                            Object.keys(values || {}).forEach(function (key) {
                                const value = values[key];
                                if (value !== undefined && value !== null && value !== '') {
                                    clean[key] = value;
                                }
                            });
                            dt.applyFilters(clean, undefined);
                        }}
                    >
                        {(entity.filters || []).map(function (filter) {
                            return (
                                <Form.Item key={filter.name} name={filter.name} label={null}>
                                    {FilterInput(filter)}
                                </Form.Item>
                            );
                        })}
                        <Space>
                            <Button type="primary" htmlType="submit">查询</Button>
                            <Button
                                onClick={function () {
                                    form.resetFields();
                                    dt.resetFilters();
                                }}
                            >
                                重置
                            </Button>
                        </Space>
                    </Form>
                </div>
            }
        >
            <Table {...dt.tableProps} columns={columns} />
            <EntityForm
                entity={entity}
                id={editing ? editing.id : undefined}
                open={!!editing}
                onClose={function () { setEditing(null); }}
                onSaved={function (isEdit) {
                    setEditing(null);
                    toast((isEdit ? '保存' : '新增') + entity.title + '成功', 'success');
                    dt.refresh(isEdit);
                }}
            />
        </Card>
    );
}
