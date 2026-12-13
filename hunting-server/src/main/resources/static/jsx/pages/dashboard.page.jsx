/**
 * 仪表盘页面模块。
 * 统计数据：直开页面时用模板内联的 window.__PAGE_DATA__ 首屏渲染，
 * SPA 导航进入时通过 /admin/api/dashboard/stats 接口获取。
 */
import { Card, Statistic } from 'antd';
import { apiFetch } from '../core/http.js';
import { pageData, url } from '../core/context.js';

const { useState, useEffect } = React;

const QUICK_LINKS = [
    { path: '/admin/tasks', title: '任务管理', desc: '查看任务状态与进度' },
    { path: '/admin/candidates', title: '候选人', desc: '来源、沟通状态、是否入库' },
    { path: '/admin/accounts', title: '账号管理', desc: '账号与渠道/节点绑定关系' },
    { path: '/admin/channels', title: '渠道管理', desc: '渠道权重与登录方式' },
    { path: '/admin/edge-nodes', title: '边缘节点', desc: '节点存活与 Token 配置' },
    { path: '/admin/users', title: '用户管理', desc: '后台账号启停' }
];

function Dashboard() {
    const [stats, setStats] = useState((pageData().stats) || {});

    // SPA 局部导航进入时拉取最新统计；失败则保留内联数据
    useEffect(function () {
        let alive = true;
        apiFetch('/admin/api/dashboard/stats').then(function (data) {
            if (alive && data) {
                setStats(data);
            }
        }).catch(function () {
            // 保持内联数据或空值，不打扰用户
        });
        return function () { alive = false; };
    }, []);

    return (
        <>
            <div className="app-stat-grid">
                <Card bordered={false}>
                    <Statistic title="任务总数" value={stats.tasks || 0} />
                    <Card.Meta description="采集 / 上传 / 沟通任务" />
                </Card>
                <Card bordered={false}>
                    <Statistic title="候选人" value={stats.candidates || 0} />
                    <Card.Meta description="去重后入库" />
                </Card>
                <Card bordered={false}>
                    <Statistic title="账号" value={stats.accounts || 0} />
                    <Card.Meta description="渠道采集账号" />
                </Card>
                <Card bordered={false}>
                    <Statistic
                        title="渠道 / 节点"
                        value={stats.channels || 0}
                        suffix={<span style={{ fontSize: 16, color: '#999' }}>/ {stats.edgeNodes || 0}</span>}
                    />
                    <Card.Meta description="渠道数 / 边缘节点数" />
                </Card>
            </div>

            <Card bordered={false} title="快捷入口">
                <div className="app-quick-grid">
                    {QUICK_LINKS.map(function (item) {
                        return (
                            <a key={item.path} className="app-quick-card" href={url(item.path)}>
                                <strong>{item.title}</strong>
                                <span>{item.desc}</span>
                            </a>
                        );
                    })}
                </div>
            </Card>
        </>
    );
}

export default {
    render: function () {
        return <Dashboard />;
    }
};
