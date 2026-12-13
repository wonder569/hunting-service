/**
 * 后台整体布局：antd ConfigProvider + App（全局提示上下文）
 * + 深色侧边栏 + 顶栏（页面标题 / 当前用户 / 退出）+ 内容区。
 *
 * SPA 模式：pageKey 由 App 状态提供，菜单点击走 onNavigate（局部刷新）；
 * 未传 onNavigate 时回退整页跳转。
 */
import { Layout, Menu, ConfigProvider, App as AntApp, Avatar, Dropdown, Space, Typography } from 'antd';

const { useState, useEffect } = React;
const { Header, Sider, Content } = Layout;
const { Text } = Typography;

import { url, pageInfo } from '../core/context.js';
import { NAV_ITEMS, activeMenuFromPath, pageTitleOf } from './menu.js';
import { registerAppApi } from '../ui/message.js';

const zhCN = window.antd && window.antd.locales && window.antd.locales.zh_CN;

/** 把 antd App 上下文中的 message/modal 注册给全局工具层。 */
function AppBridge() {
    const { message, modal } = AntApp.useApp();
    useEffect(function () {
        registerAppApi({ message: message, modal: modal });
    }, [message, modal]);
    return null;
}

function Sidebar(props) {
    const page = pageInfo();
    const [selected, setSelected] = useState(props.pageKey || page.menu || activeMenuFromPath());
    const items = NAV_ITEMS.map(function (item) {
        return { key: item.key, label: item.label };
    });
    // 受控：跟随外部 pageKey（SPA 导航时由 App 更新）
    useEffect(function () {
        if (props.pageKey) {
            setSelected(props.pageKey);
        }
    }, [props.pageKey]);
    return (
        <Sider theme="dark" width={216} className="app-sider">
            <div className="app-logo">HUNTING ADMIN</div>
            <div className="app-sider-caption">数据管理</div>
            <Menu
                theme="dark"
                mode="inline"
                selectedKeys={[selected]}
                items={items}
                onClick={function (info) {
                    const hit = NAV_ITEMS.find(function (item) { return item.key === info.key; });
                    if (!hit) {
                        return;
                    }
                    if (props.onNavigate) {
                        setSelected(hit.key);
                        props.onNavigate(hit.key);
                    } else {
                        location.href = url(hit.path);
                    }
                }}
            />
            <div className="app-sider-footer">Thymeleaf + React + Ant Design</div>
        </Sider>
    );
}

async function doLogout() {
    const headers = {};
    const token = document.querySelector('meta[name="_csrf"]');
    const headerName = document.querySelector('meta[name="_csrf_header"]');
    if (token && headerName && token.content && headerName.content) {
        headers[headerName.content] = token.content;
    }
    try {
        await fetch(url('/logout'), { method: 'POST', headers: headers });
    } finally {
        location.href = url('/login?logout');
    }
}

function Topbar(props) {
    const page = pageInfo();
    const title = (props.pageKey && pageTitleOf(props.pageKey)) || page.title || '页面';
    const items = [{ key: 'logout', label: '退出登录' }];
    return (
        <Header className="app-header">
            <div className="app-header-title">
                <Text type="secondary">中后台模板管理系统</Text>
                <span className="app-header-sep">/</span>
                <Text strong>{title}</Text>
            </div>
            <Dropdown
                menu={{
                    items: items,
                    onClick: function (info) {
                        if (info.key === 'logout') {
                            doLogout();
                        }
                    }
                }}
                placement="bottomRight"
            >
                <Space className="app-user-box">
                    <Avatar style={{ background: '#4f46e5' }}>
                        {(page.user || 'A').substring(0, 1).toUpperCase()}
                    </Avatar>
                    <span>{page.user || '未登录'}</span>
                </Space>
            </Dropdown>
        </Header>
    );
}

export default function AdminLayout(props) {
    return (
        <ConfigProvider locale={zhCN} theme={{ token: { colorPrimary: '#4f46e5' } }}>
            <AntApp>
                <AppBridge />
                <Layout style={{ minHeight: '100vh' }}>
                    <Sidebar pageKey={props.pageKey} onNavigate={props.onNavigate} />
                    <Layout>
                        <Topbar pageKey={props.pageKey} />
                        <Content className="app-content">{props.children}</Content>
                    </Layout>
                </Layout>
            </AntApp>
        </ConfigProvider>
    );
}
