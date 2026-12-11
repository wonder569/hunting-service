/**
 * 浏览器端 JSX 模块加载器。
 *
 * Babel standalone 只编译 text/babel 入口脚本本身，入口 import 的文件会被浏览器
 * 原生加载，JSX 无法编译。这里自行接管模块图：fetch 源码 → Babel 转成 SystemJS
 * 格式 → 按依赖拓扑执行。支持 'admin/...' 裸说明符（映射到 /jsx/）与相对路径。
 *
 * 依赖：全局 Babel（@babel/standalone），须在本脚本之前加载。
 */
(function () {
    'use strict';
    var CTX = (window.__CTX__ || '/').replace(/\/+$/, '');
    var PREFIX = '/jsx/';
    var registry = {};

    /** UMD 全局库的虚拟模块：import 'antd' / 'react' 直接映射到全局对象。 */
    var VENDOR = {
        'react': function () { return window.React; },
        'react-dom': function () { return window.ReactDOM; },
        'react-dom/client': function () {
            return { createRoot: window.ReactDOM && window.ReactDOM.createRoot };
        },
        'antd': function () { return window.antd; }
    };

    function normalize(path) {
        var parts = [];
        path.split('/').forEach(function (part) {
            if (part === '..') {
                parts.pop();
            } else if (part !== '.' && part !== '') {
                parts.push(part);
            }
        });
        return '/' + parts.join('/');
    }

    function resolveSpec(spec, importer) {
        if (VENDOR[spec]) {
            return spec;
        }
        if (spec.indexOf('admin/') === 0) {
            return normalize(PREFIX + spec.slice('admin/'.length));
        }
        if (spec.charAt(0) === '/') {
            return normalize(spec);
        }
        var dir = importer ? importer.slice(0, importer.lastIndexOf('/') + 1) : PREFIX;
        return normalize(dir + spec);
    }

    var IMPORT_RE = /^[ \t]*import\s+(?:[\w$*{}\s,]+\s+from\s+)?['"]([^'"]+)['"];?[ \t]*$/gm;

    /** 按路径缓存“加载+执行完成”的 Promise：并发导入共享同一份，避免竞态读到空 exports。 */
    var pending = {};

    function loadModule(path) {
        if (VENDOR[path]) {
            return Promise.resolve({ exports: VENDOR[path]() });
        }
        if (pending[path]) {
            return pending[path];
        }
        var mod = { exports: {} };
        pending[path] = fetch(CTX + path).then(function (res) {
            if (!res.ok) {
                throw new Error('HTTP ' + res.status + ': ' + path);
            }
            return res.text();
        }).then(function (src) {
            var specs = [];
            var match;
            IMPORT_RE.lastIndex = 0;
            while ((match = IMPORT_RE.exec(src)) !== null) {
                specs.push(match[1]);
            }
            var compiled = Babel.transform(src, {
                presets: ['react'],
                plugins: ['transform-modules-systemjs'],
                sourceType: 'module',
                filename: path
            }).code;
            return Promise.all(specs.map(function (spec) {
                return loadModule(resolveSpec(spec, path));
            })).then(function (deps) {
                var declare = null;
                new Function('System', compiled)({
                    register: function (dependencies, dcl) { declare = dcl; }
                });
                if (!declare) {
                    throw new Error('模块未编译为 SystemJS 格式: ' + path);
                }
                var r = declare(function (name, value) {
                    // Babel systemjs 格式：_export("name", value)
                    if (typeof name === 'string') {
                        setExport(name, value);
                        return;
                    }
                    // 兼容旧格式：_export({ name: value })
                    if (name && typeof name === 'object') {
                        Object.keys(name).forEach(function (key) {
                            setExport(key, name[key]);
                        });
                    }
                });
                function setExport(key, value) {
                    Object.defineProperty(mod.exports, key, {
                        get: function () { return value; },
                        enumerable: true,
                        configurable: true
                    });
                }
                var setters = r.setters || [];
                setters.forEach(function (setter, index) {
                    if (setter && deps[index]) {
                        setter(deps[index].exports);
                    }
                });
                r.execute();
                registry[path] = mod;
                return mod;
            });
        }).catch(function (error) {
            delete pending[path];
            throw error;
        });
        return pending[path];
    }

    /** 页面入口：__jsxLoad('/jsx/pages/tasks.jsx')，返回 Promise 便于测试与调试。 */
    window.__jsxLoad = function (entry) {
        return loadModule(normalize(entry)).catch(function (error) {
            console.error('[jsx] 模块加载失败:', error);
            var root = document.getElementById('root');
            if (root) {
                root.innerHTML = '<pre style="color:#c00;padding:24px;white-space:pre-wrap">'
                    + '模块加载失败：' + (error && error.message ? error.message : error)
                    + '</pre>';
            }
        });
    };
})();
