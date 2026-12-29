import { createRouter, createWebHistory } from 'vue-router'
import { getAccessToken, hasUsableToken } from '@/auth/session'
import { validateSession } from '@/services/auth'


const routes = [
    {
        path: '/login',
        name: 'login',
        meta: { title: '登录', guestOnly: true },
        component: () => import('@/views/LoginView.vue'),
    },
    {
        path: '/edge-nodes/:nodeId/inspector',
        name: 'mcp-inspector',
        meta: { title: 'MCP Inspector', requiresAuth: true },
        component: () => import('@/views/EdgeNodesView/McpInspectorPage.vue'),
    },
    {
        path: '/',
        meta: { title: '管理控制台', requiresAuth: true },
        component: () => import('@/layout/AppLayout.vue'),
        redirect: "/channels",
        children: [
            {
                path: 'accounts',
                meta: { title: '账号管理', resource: 'accounts' },
                component: () => import('@/views/AccountsView.vue'),
            },
            {
                path: 'channels',
                meta: { title: '渠道管理', resource: 'channels' },
                component: () => import('@/views/ChannelsView/index.vue'),
            },
            {
                path: 'edge-nodes',
                meta: { title: '节点管理', resource: 'edge-nodes' },
                component: () => import('@/views/EdgeNodesView/index.vue'),
            },
            {
                path: 'tasks',
                meta: { title: '任务管理', resource: 'tasks' },
                component: () => import('@/views/TasksView.vue'),
            },
            {
                path: 'scheduled-tasks',
                meta: { title: '定时任务', resource: 'scheduled-tasks' },
                component: () => import('@/views/ScheduledTasksView.vue'),
            },
            {
                path: 'users',
                meta: { title: '系统用户', resource: 'users' },
                component: () => import('@/views/UsersView.vue'),
            },
            {
                path: 'operate-descript',
                meta: { title: '使用说明', resource: 'operate-descript' },
                component: () => import('@/views/OperateDescript.vue'),
            },
        ]
    },
]

export const router = createRouter({
    history: createWebHistory(import.meta.env.BASE_URL),
    routes,
})

router.beforeEach(async (to) => {
    const hasToken = Boolean(getAccessToken())
    if (to.meta.requiresAuth && !hasToken) {
        return { name: 'login', query: { redirect: to.fullPath } }
    }

    if (hasToken) {
        try {
            await validateSession()
        } catch {
            if (to.meta.requiresAuth) {
                return { name: 'login', query: { redirect: to.fullPath, error: 'unavailable' } }
            }
            return { name: 'login', query: { error: 'unavailable' } }
        }

        if (to.name === 'login' && hasUsableToken()) {
            return '/channels'
        }
    }

    return true
})