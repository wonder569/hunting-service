/**
 * Groovy 脚本正文编辑弹窗：脚本内容独立于基础信息，通过
 * GET/PUT resource/{id}/content 加载与保存。
 */
import { Modal, Form, Alert } from 'antd';
import { apiJson, errorText } from '../core/http.js';
import CodeEditor from './CodeEditor.jsx';

const { useState, useEffect, useCallback } = React;

export default function ScriptContentModal(props) {
    const { entity, row, open, onClose, onSaved } = props;
    const [form] = Form.useForm();
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState('');

    const path = entity.resource + '/' + row.id + '/content';
    const label = row.title ? row.title : '#' + row.id;

    useEffect(function () {
        if (!open) {
            return;
        }
        let alive = true;
        setError('');
        form.resetFields();
        (async function () {
            try {
                const detail = await apiJson(path, 'GET');
                if (alive) {
                    form.setFieldsValue({ scriptContent: (detail && detail.scriptContent) || '' });
                }
            } catch (e) {
                if (alive) {
                    setError(errorText(e));
                }
            }
        })();
        return function () { alive = false; };
    }, [open, path]);

    const onFinish = useCallback(async function (values) {
        setSubmitting(true);
        setError('');
        try {
            await apiJson(path, 'PUT', { scriptContent: values.scriptContent });
            if (onSaved) {
                onSaved();
            }
        } catch (e) {
            setError(errorText(e));
        } finally {
            setSubmitting(false);
        }
    }, [path, onSaved]);

    return (
        <Modal
            title={'编辑脚本内容 - ' + label}
            open={open}
            width={1120}
            confirmLoading={submitting}
            okText="保存脚本"
            cancelText="取消"
            onCancel={onClose}
            onOk={function () { form.submit(); }}
            maskClosable={false}
            destroyOnClose
        >
            <Form form={form} layout="vertical" onFinish={onFinish}>
                {error ? <Alert type="error" showIcon message={error} className="app-form-error" /> : null}
                <Form.Item
                    name="scriptContent"
                    label="脚本内容（Groovy）"
                    extra="Tab 缩进 4 空格；Shift+Tab 反缩进；Ctrl+/ 切换行注释；Ctrl+S 提交保存"
                    rules={[{ required: true, message: '脚本内容不能为空' }]}
                >
                    <CodeEditor rows={22} onSubmit={function () { form.submit(); }} />
                </Form.Item>
            </Form>
        </Modal>
    );
}
