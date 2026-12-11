/**
 * 通用新增 / 编辑表单弹窗。
 * 表单结构完全由 entity.fields(options) 驱动，支持：
 *   hidden / text / email / password / url / number / textarea / code / select / checkbox
 * 字段可用 { required, placeholder, help, options, rows, col, min, max, step } 描述。
 * 提交契约：新增 POST resource，编辑 PUT resource/{id}；id 字段不参与提交。
 */
import { Modal, Form, Input, InputNumber, Select, Checkbox, Row, Col, Alert } from 'antd';
import { apiJson, errorText } from '../core/http.js';
import CodeEditor from './CodeEditor.jsx';

const { useState, useEffect, useMemo, useCallback } = React;

const MODAL_WIDTH = { lg: 880, xl: 1120 };

/** 初始值规整：select 空串转 undefined、checkbox 转布尔。 */
function normalizeInitial(fields, data) {
    const result = Object.assign({}, data);
    fields.forEach(function (field) {
        const type = field.type || 'text';
        if (type === 'checkbox') {
            result[field.name] = result[field.name] === true || result[field.name] === 'true'
                || result[field.name] === 1 || result[field.name] === '1';
        } else if (type === 'select' && (result[field.name] === '' || result[field.name] === null || result[field.name] === undefined)) {
            result[field.name] = field.value === undefined ? undefined : field.value;
        }
    });
    return result;
}

/** 提交值收集，与旧版 collectValues 行为一致。 */
function collectValues(fields, values) {
    const payload = {};
    fields.forEach(function (field) {
        if (!field.name) {
            return;
        }
        const type = field.type || 'text';
        const raw = values[field.name];
        if (type === 'code') {
            payload[field.name] = raw === undefined || raw === null ? '' : String(raw);
        } else if (type === 'checkbox') {
            payload[field.name] = raw === true;
        } else if (type === 'number') {
            const text = raw === undefined || raw === null ? '' : String(raw).trim();
            payload[field.name] = text === '' ? null : Number(text);
        } else if (type === 'hidden') {
            payload[field.name] = raw === undefined || raw === null || String(raw).trim() === '' ? null : raw;
        } else {
            payload[field.name] = raw === undefined || raw === null ? '' : String(raw).trim();
        }
        if (field.transform) {
            payload[field.name] = field.transform(payload[field.name]);
        }
    });
    return payload;
}

function toOptions(field) {
    const options = field.options || [];
    return options.map(function (option) {
        return typeof option === 'object' ? option : { value: option, label: option };
    });
}

export default function EntityForm(props) {
    const entity = props.entity;
    const open = props.open;
    const isEdit = props.id !== undefined && props.id !== null;
    const [form] = Form.useForm();
    const [detail, setDetail] = useState({});
    const [options, setOptions] = useState({});
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState('');

    const fields = useMemo(function () {
        return entity.fields ? entity.fields(options) : [];
    }, [entity, options]);

    // 打开时加载详情与异步选项（账号表单的渠道 / 节点下拉）
    useEffect(function () {
        if (!open) {
            return;
        }
        let alive = true;
        setError('');
        setDetail({});
        setOptions({});
        form.resetFields();
        (async function () {
            try {
                const results = await Promise.all([
                    isEdit ? apiJson(entity.resource + '/' + props.id, 'GET') : Promise.resolve({}),
                    entity.loadOptions ? entity.loadOptions() : Promise.resolve({})
                ]);
                if (!alive) {
                    return;
                }
                const loaded = results[0] || {};
                const opts = results[1] || {};
                setDetail(loaded);
                setOptions(opts);
                const initial = Object.assign({}, entity.defaults ? entity.defaults() : {}, loaded);
                form.setFieldsValue(normalizeInitial(fields, initial));
            } catch (e) {
                if (alive) {
                    setError(errorText(e));
                }
            }
        })();
        return function () { alive = false; };
    }, [open, props.id]);

    const onFinish = useCallback(async function (values) {
        const payload = collectValues(fields, values);
        delete payload.id;
        setSubmitting(true);
        setError('');
        try {
            await apiJson(
                isEdit ? entity.resource + '/' + props.id : entity.resource,
                isEdit ? 'PUT' : 'POST',
                payload
            );
            if (props.onSaved) {
                props.onSaved(isEdit);
            }
        } catch (e) {
            setError(errorText(e));
        } finally {
            setSubmitting(false);
        }
    }, [entity, fields, isEdit, props.id, props.onSaved]);

    function renderControl(field) {
        const type = field.type || 'text';
        if (type === 'textarea') {
            return <Input.TextArea rows={field.rows || 4} placeholder={field.placeholder} />;
        }
        if (type === 'code') {
            return (
                <CodeEditor
                    rows={field.rows || 14}
                    placeholder={field.placeholder}
                    onSubmit={function () { form.submit(); }}
                />
            );
        }
        if (type === 'select') {
            return (
                <Select
                    options={toOptions(field)}
                    placeholder={field.placeholder || '请选择'}
                    allowClear={!field.required}
                />
            );
        }
        if (type === 'checkbox') {
            return <Checkbox>{field.checkLabel || field.label || field.name}</Checkbox>;
        }
        if (type === 'number') {
            return (
                <InputNumber
                    style={{ width: '100%' }}
                    min={field.min}
                    max={field.max}
                    step={field.step}
                    placeholder={field.placeholder}
                />
            );
        }
        if (type === 'password') {
            return <Input.Password placeholder={field.placeholder} autoComplete="new-password" />;
        }
        return <Input type={type} placeholder={field.placeholder} autoComplete="off" />;
    }

    const body = (
        <Form form={form} layout="vertical" onFinish={onFinish}>
            {error ? <Alert type="error" showIcon message={error} className="app-form-error" /> : null}
            <Row gutter={16}>
                {fields.map(function (field) {
                    const type = field.type || 'text';
                    if (type === 'hidden') {
                        return (
                            <Form.Item key={field.name} name={field.name} hidden>
                                <Input type="hidden" />
                            </Form.Item>
                        );
                    }
                    return (
                        <Col key={field.name} span={field.col === 12 ? 24 : 12}>
                            <Form.Item
                                name={field.name}
                                label={type === 'checkbox' ? null : (field.label || field.name)}
                                valuePropName={type === 'checkbox' ? 'checked' : 'value'}
                                extra={field.help}
                                rules={field.required && type !== 'checkbox'
                                    ? [{ required: true, message: (field.label || field.name) + '不能为空' }]
                                    : undefined}
                            >
                                {renderControl(field)}
                            </Form.Item>
                        </Col>
                    );
                })}
            </Row>
        </Form>
    );

    return (
        <Modal
            title={(isEdit ? '编辑' : '新增') + entity.title}
            open={open}
            width={MODAL_WIDTH[entity.formSize || 'lg']}
            confirmLoading={submitting}
            okText={isEdit ? '保存' : '创建'}
            cancelText="取消"
            onCancel={props.onClose}
            onOk={function () { form.submit(); }}
            maskClosable={false}
            destroyOnClose
        >
            {body}
        </Modal>
    );
}
