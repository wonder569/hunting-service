/**
 * 后台整体布局：antd ConfigProvider + App（全局提示上下文）
 * + 深色侧边栏 + 顶栏（页面标题 / 当前用户 / 退出）+ 内容区。
 */
import { Layout, Menu, ConfigProvider, App as AntApp, Avatar, Dropdown, Space, Typography } from 'antd';

const { useState, useEffect } = React;
const { Header, Sider, Content } = Layout;
const { Text } = Typography;

import { url, pageInfo } from '../core/context.js';
import { NAV_ITEMS, activeMenuFromPath } from './menu.js';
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

function Sidebar() {
    const page = pageInfo();
    const [selected, setSelected] = useState(page.menu || activeMenuFromPath());
    const items = NAV_ITEMS.map(function (item) {
        return { key: item.key, label: item.label };
    });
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
                    if (hit) {
                        setSelected(hit.key);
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

function Topbar() {
    const page = pageInfo();
    const items = [{ key: 'logout', label: '退出登录' }];
    return (
        <Header className="app-header">
            <div className="app-header-title">
                <Text type="secondary">中后台模板管理系统</Text>
                <span className="app-header-sep">/</span>
                <Text strong>{page.title || '页面'}</Text>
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
                    <Sidebar />
                    <Layout>
                        <Topbar />
                        <Content className="app-content">{props.children}</Content>
                    </Layout>
                </Layout>
            </AntApp>
        </ConfigProvider>
    );
}
