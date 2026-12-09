/**
 * 基于 jQuery + Bootstrap 5 的通用弹窗组件。
 *
 * 提供两种用法：
 *   $.adminModal.open({ title, fields, data, onSubmit(values, api), onError(xhr, api), ... })
 *   $.adminModal.confirm({ title, message, danger, onConfirm(api) })
 *
 * fields 支持：
 *   { name, label, type, value, required, placeholder, help, options, rows, col, min, max, step }
 *   type: text / email / password / number / url / textarea / select / checkbox / hidden / datetime-local
 *
 * onSubmit / onConfirm 可返回 jqXHR 或任意 thenable；组件负责提交态、错误展示与成功关闭。
 */
(function ($) {
    'use strict';

    var sequence = 0;
    var activeModals = [];

    function escapeHtml(value) {
        if (value === null || value === undefined) {
            return '';
        }
        return String(value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function isChecked(value) {
        return value === true || value === 'true' || value === 1 || value === '1';
    }

    function optionsHtml(field, value) {
        var options = field.options || [];
        var html = '<option value="">' + escapeHtml(field.placeholder || '请选择') + '</option>';
        $.each(options, function (_, option) {
            var item = typeof option === 'object' ? option : { value: option, label: option };
            var selected = String(item.value) === String(value == null ? '' : value) ? ' selected' : '';
            html += '<option value="' + escapeHtml(item.value) + '"' + selected + '>'
                + escapeHtml(item.label) + '</option>';
        });
        return html;
    }

    function fieldHtml(field, prefix) {
        var name = field.name;
        var id = prefix + '-' + name;
        var value = field.value;
        var type = field.type || 'text';
        var required = field.required ? ' required' : '';

        if (type === 'hidden') {
            return '<input type="hidden" name="' + escapeHtml(name) + '" value="' + escapeHtml(value) + '">';
        }

        var col = field.col === 12 ? 'col-12' : 'col-md-6';
        var html = '<div class="col-12 col-md-' + (field.col === 12 ? 12 : 6) + '">';
        html += '<label class="form-label" for="' + escapeHtml(id) + '">' + escapeHtml(field.label || name) + '</label>';

        if (type === 'textarea') {
            html += '<textarea class="form-control" id="' + escapeHtml(id) + '" name="' + escapeHtml(name)
                + '" rows="' + (field.rows || 4) + '"' + required
                + ' placeholder="' + escapeHtml(field.placeholder || '') + '">' + escapeHtml(value) + '</textarea>';
        } else if (type === 'select') {
            html += '<select class="form-select" id="' + escapeHtml(id) + '" name="' + escapeHtml(name) + '"'
                + required + '>' + optionsHtml(field, value) + '</select>';
        } else if (type === 'checkbox') {
            html += '<div class="form-check mt-2">'
                + '<input class="form-check-input" type="checkbox" id="' + escapeHtml(id) + '" name="'
                + escapeHtml(name) + '"' + (isChecked(value) ? ' checked' : '') + '>'
                + '<label class="form-check-label" for="' + escapeHtml(id) + '">'
                + escapeHtml(field.checkLabel || field.label || name) + '</label></div>';
        } else {
            var extra = '';
            if (field.min !== undefined && field.min !== null) {
                extra += ' min="' + escapeHtml(field.min) + '"';
            }
            if (field.max !== undefined && field.max !== null) {
                extra += ' max="' + escapeHtml(field.max) + '"';
            }
            if (field.step !== undefined && field.step !== null) {
                extra += ' step="' + escapeHtml(field.step) + '"';
            }
            html += '<input class="form-control" type="' + escapeHtml(type) + '" id="' + escapeHtml(id)
                + '" name="' + escapeHtml(name) + '" value="' + escapeHtml(value) + '"' + required
                + ' placeholder="' + escapeHtml(field.placeholder || '') + '"' + extra + '>';
        }

        if (field.help) {
            html += '<div class="form-text">' + escapeHtml(field.help) + '</div>';
        }
        return html + '</div>';
    }

    function collectValues($form, fields) {
        var values = {};
        $.each(fields, function (_, field) {
            if (!field.name) {
                return;
            }
            var $el = $form.find('[name="' + field.name + '"]').first();
            if (!$el.length) {
                return;
            }
            var type = field.type || 'text';
            var raw = $.trim($el.val() == null ? '' : String($el.val()));
            if (type === 'checkbox') {
                values[field.name] = $el.prop('checked');
            } else if (type === 'number') {
                values[field.name] = raw === '' ? null : Number(raw);
            } else if (type === 'hidden' && raw === '') {
                values[field.name] = null;
            } else {
                values[field.name] = raw;
            }
            if (field.transform) {
                values[field.name] = field.transform(values[field.name]);
            }
        });
        return values;
    }

    function defaultErrorText(xhr) {
        if (xhr && xhr.responseJSON && xhr.responseJSON.message) {
            return xhr.responseJSON.message;
        }
        if (xhr && xhr.status === 403) {
            return '没有权限或会话已失效，请刷新页面重试';
        }
        return '操作失败' + (xhr && xhr.status ? '（' + xhr.status + '）' : '');
    }

    function build(options, bodyHtml) {
        sequence += 1;
        var prefix = 'admin-modal-' + sequence;
        var sizeClass = options.size === 'lg' ? 'modal-lg' : (options.size === 'xl' ? 'modal-xl' : '');
        var submitClass = options.danger ? 'btn-danger' : 'btn-primary';

        var $modal = $([
            '<div class="modal fade admin-modal" tabindex="-1" aria-hidden="true">',
            '  <div class="modal-dialog modal-dialog-centered modal-dialog-scrollable ' + sizeClass + '">',
            '    <div class="modal-content">',
            '      <form class="admin-modal-form">',
            '        <div class="modal-header">',
            '          <h5 class="modal-title"></h5>',
            '          <button type="button" class="btn-close" data-admin-modal-close aria-label="关闭"></button>',
            '        </div>',
            '        <div class="modal-body">',
            '          <div class="admin-modal-error alert alert-danger d-none mb-3"></div>',
            bodyHtml,
            '        </div>',
            '        <div class="modal-footer">',
            '          <button type="button" class="btn btn-sm btn-outline-secondary" data-admin-modal-close>取消</button>',
            '          <button type="submit" class="btn btn-sm ' + submitClass + '" data-admin-modal-submit>'
                + escapeHtml(options.submitText || '确定') + '</button>',
            '        </div>',
            '      </form>',
            '    </div>',
            '  </div>',
            '</div>'
        ].join(''));

        $modal.find('.modal-title').text(options.title || '提示');
        $('body').append($modal);

        var instance = window.bootstrap && window.bootstrap.Modal
            ? new window.bootstrap.Modal($modal[0], { backdrop: 'static', keyboard: true })
            : null;

        var api = {
            element: $modal,
            close: function () {
                if (instance) {
                    instance.hide();
                } else {
                    $modal.modal('hide');
                }
            },
            clearError: function () {
                $modal.find('.admin-modal-error').addClass('d-none').text('');
            },
            error: function (message) {
                $modal.find('.admin-modal-error').removeClass('d-none').text(message || '操作失败');
            },
            submitting: function (busy) {
                var $submit = $modal.find('[data-admin-modal-submit]');
                $submit.prop('disabled', !!busy);
                if (busy) {
                    $submit.data('original-text', $submit.text()).text('处理中…');
                } else if ($submit.data('original-text')) {
                    $submit.text($submit.data('original-text'));
                }
            },
            setField: function (name, value) {
                $modal.find('[name="' + name + '"]').val(value);
            }
        };

        activeModals.push(api);
        $modal.on('click', '[data-admin-modal-close]', function () {
            api.close();
        });
        $modal.on('hidden.bs.modal', function () {
            if (instance) {
                instance.dispose();
            }
            $modal.remove();
            activeModals = activeModals.filter(function (item) {
                return item !== api;
            });
            if (options.onClose) {
                options.onClose();
            }
        });
        instance ? instance.show() : $modal.modal('show');
        return api;
    }

    function handleResult(result, options, api) {
        api.submitting(true);
        api.clearError();
        $.when(result)
            .done(function (response) {
                if (options.onSuccess) {
                    options.onSuccess(response);
                }
                if (options.closeOnSuccess !== false) {
                    api.close();
                }
            })
            .fail(function (xhr) {
                if (options.onError) {
                    options.onError(xhr, api);
                } else {
                    api.error(defaultErrorText(xhr));
                }
            })
            .always(function () {
                api.submitting(false);
            });
    }

    $.adminModal = {
        closeAll: function () {
            activeModals.slice().forEach(function (api) {
                api.close();
            });
        },
        open: function (options) {
            options = options || {};
            var fields = options.fields || [];
            var data = options.data || {};
            var resolved = $.map(fields, function (field) {
                var copy = $.extend({}, field);
                if (Object.prototype.hasOwnProperty.call(data, copy.name)) {
                    copy.value = data[copy.name];
                }
                return copy;
            });
            var prefix = 'admin-modal-' + (sequence + 1);
            var body = '<div class="row g-3">';
            $.each(resolved, function (_, field) {
                body += fieldHtml(field, prefix);
            });
            body += '</div>';
            if (options.contentHtml) {
                body += options.contentHtml;
            }

            var api = build(options, body);
            api.element.find('.admin-modal-form').on('submit', function (event) {
                event.preventDefault();
                if ($(this).find('[data-admin-modal-submit]').prop('disabled')) {
                    return;
                }
                var values = collectValues($(this), resolved);
                var result;
                try {
                    result = options.onSubmit ? options.onSubmit(values, api) : null;
                } catch (error) {
                    api.error(error && error.message ? error.message : '提交失败');
                    return;
                }
                handleResult(result, options, api);
            });
            return api;
        },

        confirm: function (options) {
            options = options || {};
            var message = options.html
                ? options.message
                : '<p class="mb-0">' + escapeHtml(options.message || '确认执行该操作吗？') + '</p>';
            return $.adminModal.open({
                title: options.title || '操作确认',
                size: 'sm',
                danger: options.danger !== false,
                submitText: options.confirmText || '确认',
                closeOnSuccess: options.closeOnSuccess !== false,
                onClose: options.onClose,
                onError: options.onError,
                onSuccess: options.onSuccess,
                onSubmit: function (values, api) {
                    return options.onConfirm ? options.onConfirm(api) : null;
                },
                fields: [],
                contentHtml: message
            });
        }
    };
})(jQuery);
