<template>
  <div
    class="app-layout"
    :class="{
      'sidebar-collapsed': sidebarCollapsed && !isMobile,
      'mobile-menu-open': mobileMenuOpen && isMobile,
    }"
    @keydown.esc.window="mobileMenuOpen = false"
  >
    <button
      v-if="isMobile && mobileMenuOpen"
      class="sidebar-backdrop"
      aria-label="关闭导航菜单"
      @click="mobileMenuOpen = false"
    />

    <aside class="sidebar" aria-label="主导航">
      <RouterLink class="brand" to="/channels" @click="closeMobileMenu">
        <span class="brand-mark"><Operation /></span>
        <span class="brand-copy">
          <strong>HUNTING</strong>
          <span>管理控制台</span>
        </span>
      </RouterLink>

      <div class="nav-caption">工作空间</div>
      <nav class="navigation">
        <RouterLink
          v-for="item in menuItems"
          :key="item.to"
          class="nav-item"
          :class="{ active: route.path === item.to }"
          :to="item.to"
          :title="sidebarCollapsed && !isMobile ? item.label : undefined"
          :aria-label="item.label"
          :aria-current="route.path === item.to ? 'page' : undefined"
          @click="closeMobileMenu"
        >
          <component :is="item.icon" class="nav-icon" />
          <span class="nav-label">{{ item.label }}</span>
          <span v-if="item.to === route.path" class="active-indicator" />
        </RouterLink>
      </nav>

      <div class="sidebar-bottom">
        <div class="sidebar-version">
          <span class="version-mark">H</span>
          <span class="version-copy">Hunting Service <small>管理平台</small></span>
        </div>
      </div>
    </aside>

    <div class="main-column">
      <header class="topbar">
        <div class="topbar-start">
          <button
            class="icon-button menu-toggle"
            type="button"
            :aria-label="isMobile ? (mobileMenuOpen ? '关闭导航菜单' : '打开导航菜单') : (sidebarCollapsed ? '展开侧栏' : '收起侧栏')"
            :aria-expanded="isMobile ? mobileMenuOpen : !sidebarCollapsed"
            @click="toggleSidebar"
          >
            <component :is="isMobile ? Operation : (sidebarCollapsed ? Expand : Fold)" />
          </button>
        </div>

        <div class="topbar-end">
          <div class="topbar-status"><span class="status-dot" />系统正常</div>
          <span class="topbar-divider" />
          <el-dropdown trigger="click" @command="handleProfileCommand">
            <button class="profile-button" type="button" :aria-label="`当前用户：${currentUsername}`">
              <span class="profile-avatar">{{ currentUsername.slice(0, 1) || '用' }}</span>
              <span class="profile-name">{{ currentUsername || '用户' }}</span>
              <ArrowDown class="profile-chevron" />
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <main class="page-container">
        <RouterView v-slot="{ Component }">
          <Transition name="page" mode="out-in">
            <component :is="Component" />
          </Transition>
        </RouterView>
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import {
  ArrowDown,
  AlarmClock,
  Connection,
  Expand,
  Fold,
  List,
  Monitor,
  Operation,
  User,
  Wallet,
} from '@element-plus/icons-vue'
import { ElDropdown, ElDropdownItem, ElDropdownMenu, ElMessage } from 'element-plus'
import { currentUsername } from '@/auth/session'
import { logoutSession } from '@/utils/request'

const route = useRoute()
const router = useRouter()
const sidebarCollapsed = ref(false)
const mobileMenuOpen = ref(false)
const isMobile = ref(false)

const menuItems = [
  { label: '账号管理', to: '/accounts', icon: Wallet },
  { label: '渠道管理', to: '/channels', icon: Connection },
  { label: '节点管理', to: '/edge-nodes', icon: Monitor },
  { label: '任务管理', to: '/tasks', icon: List },
  { label: '定时任务', to: '/scheduled-tasks', icon: AlarmClock },
  { label: '系统用户', to: '/users', icon: User },
  { label: '使用说明', to: '/operate-descript', icon: Monitor },
]

function updateViewport() {
  isMobile.value = window.matchMedia('(max-width: 760px)').matches
  if (!isMobile.value) {
    mobileMenuOpen.value = false
  }
}

function toggleSidebar() {
  if (isMobile.value) {
    mobileMenuOpen.value = !mobileMenuOpen.value
    return
  }
  sidebarCollapsed.value = !sidebarCollapsed.value
}

function closeMobileMenu() {
  if (isMobile.value) {
    mobileMenuOpen.value = false
  }
}

async function handleProfileCommand(command: string) {
  if (command === 'logout') {
    try {
      await logoutSession()
      await router.replace({ name: 'login' })
    } catch {
      ElMessage.error('退出登录失败，请检查网络后重试')
    }
  }
}

onMounted(() => {
  updateViewport()
  window.addEventListener('resize', updateViewport)
})

onUnmounted(() => {
  window.removeEventListener('resize', updateViewport)
})
</script>

<style>
:root {
  font-family: Inter, "Segoe UI", "Microsoft YaHei", sans-serif;
  color: #20283a;
  background: #f5f7fb;
  font-synthesis: none;
  text-rendering: optimizeLegibility;
  -webkit-font-smoothing: antialiased;
  -moz-osx-font-smoothing: grayscale;
  font-optical-sizing: auto;
}

*,
*::before,
*::after {
  box-sizing: border-box;
}

html,
body,
#app {
  width: 100%;
  height: 100vh;
  margin: 0;
  padding: 0;
}



button,
a {
  font: inherit;
}

button:focus-visible,
a:focus-visible {
  outline: 3px solid #8da6ff;
  outline-offset: 3px;
}

.app-layout {
  --sidebar-width: 248px;
  height: 100vh;
  background: #f5f7fb;
}

.sidebar {
  position: fixed;
  z-index: 20;
  inset: 0 auto 0 0;
  display: flex;
  width: var(--sidebar-width);
  flex-direction: column;
  padding: 22px 14px 16px;
  overflow: hidden;
  color: #aab4ca;
  background:
    radial-gradient(ellipse at 0 0, rgb(55 82 144 / 22%), transparent 48%),
    #111a2d;
  transition: width 220ms ease, transform 220ms ease;
}

.brand {
  display: flex;
  min-height: 52px;
  align-items: center;
  gap: 12px;
  padding: 0 10px;
  margin-bottom: 38px;
  color: #f5f7ff;
  text-decoration: none;
  white-space: nowrap;
}

.brand-mark {
  display: grid;
  width: 38px;
  height: 38px;
  flex: 0 0 38px;
  place-items: center;
  border: 1px solid rgb(255 255 255 / 13%);
  border-radius: 12px;
  color: #dce5ff;
  background: linear-gradient(145deg, #536ce1, #394aab);
  font-size: 19px;
  box-shadow: 0 5px 16px rgb(34 51 115 / 35%);
}

.brand-copy,
.version-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 3px;
  overflow: hidden;
}

.brand-copy strong {
  color: #f5f7ff;
  font-size: 14px;
  letter-spacing: 1.4px;
}

.brand-copy > span {
  color: #8793ad;
  font-size: 11px;
  letter-spacing: 1px;
}

.nav-caption {
  padding: 0 12px;
  margin-bottom: 10px;
  color: #76839d;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 1.3px;
  text-transform: uppercase;
  white-space: nowrap;
}

.navigation {
  display: grid;
  gap: 5px;
}

.nav-item {
  position: relative;
  display: flex;
  min-height: 44px;
  align-items: center;
  gap: 13px;
  padding: 0 12px;
  overflow: hidden;
  border-radius: 9px;
  color: #aab4ca;
  font-size: 13px;
  text-decoration: none;
  white-space: nowrap;
  transition: color 160ms ease, background 160ms ease;
}

.nav-item:hover {
  color: #fff;
  background: rgb(255 255 255 / 6%);
}

.nav-item.active {
  color: #f8f9ff;
  background: linear-gradient(90deg, rgb(89 111 221 / 30%), rgb(89 111 221 / 13%));
  box-shadow: inset 0 0 0 1px rgb(128 148 246 / 15%);
}

.nav-icon {
  width: 18px;
  height: 18px;
  flex: 0 0 18px;
  font-size: 18px;
}

.nav-label {
  overflow: hidden;
  text-overflow: ellipsis;
}

.active-indicator {
  width: 5px;
  height: 5px;
  flex: 0 0 5px;
  margin-left: auto;
  border-radius: 50%;
  background: #a7b5ff;
  box-shadow: 0 0 9px rgb(167 181 255 / 80%);
}

.sidebar-bottom {
  display: grid;
  gap: 16px;
  margin-top: auto;
}

.system-status {
  display: flex;
  min-height: 38px;
  align-items: center;
  gap: 9px;
  padding: 0 10px;
  border: 1px solid rgb(255 255 255 / 7%);
  border-radius: 8px;
  color: #b6c0d3;
  background: rgb(255 255 255 / 4%);
  font-size: 11px;
  white-space: nowrap;
}

.status-dot {
  width: 7px;
  height: 7px;
  flex: 0 0 7px;
  border-radius: 50%;
  background: #39c991;
  box-shadow: 0 0 0 3px rgb(57 201 145 / 12%);
}

.sidebar-version {
  display: flex;
  min-height: 48px;
  align-items: center;
  gap: 10px;
  padding: 8px 7px 0;
  border-top: 1px solid rgb(255 255 255 / 8%);
  color: #aeb8cc;
  font-size: 11px;
  white-space: nowrap;
}

.version-mark {
  display: grid;
  width: 29px;
  height: 29px;
  flex: 0 0 29px;
  place-items: center;
  border-radius: 8px;
  color: #d7ddff;
  background: #283653;
  font-size: 13px;
  font-weight: 700;
}

.version-copy small {
  color: #75829c;
  font-size: 10px;
}

.main-column {
  min-width: 0;
  margin-left: var(--sidebar-width);
  transition: margin-left 220ms ease;
  height: 100%;
}

.topbar {
  z-index: 10;
  top: 0;
  display: flex;
  height: 76px;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 12px 34px;
  border-bottom: 1px solid #e8ebf2;
  background: rgb(255 255 255 / 94%);
  backdrop-filter: blur(14px);
}

.topbar-start,
.topbar-end {
  display: flex;
  min-width: 0;
  align-items: center;
}

.topbar-start {
  gap: 18px;
}

.topbar-end {
  flex: 0 0 auto;
  gap: 18px;
}

.icon-button {
  display: grid;
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  place-items: center;
  border: 1px solid #e8ebf2;
  border-radius: 9px;
  color: #606b80;
  background: #fff;
  cursor: pointer;
  font-size: 17px;
  transition: border-color 160ms ease, color 160ms ease, background 160ms ease;
}

.icon-button:hover {
  border-color: #d5dcf4;
  color: #4d61cc;
  background: #f7f8ff;
}

.breadcrumb-area {
  display: grid;
  min-width: 0;
  gap: 4px;
}

.breadcrumbs {
  display: flex;
  align-items: center;
  gap: 9px;
  color: #8a93a5;
  font-size: 11px;
  white-space: nowrap;
}

.breadcrumb-link {
  overflow: hidden;
  color: #8790a2;
  text-decoration: none;
  text-overflow: ellipsis;
}

.breadcrumb-link:hover {
  color: #5265cf;
}

.breadcrumb-separator {
  color: #c3c9d4;
}

.breadcrumb-current {
  overflow: hidden;
  color: #667187;
  text-overflow: ellipsis;
}

.page-title {
  overflow: hidden;
  margin: 0;
  color: #222b3d;
  font-size: 16px;
  font-weight: 650;
  letter-spacing: 0;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.topbar-status {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #69758b;
  font-size: 12px;
  white-space: nowrap;
}

.topbar-status .status-dot {
  width: 6px;
  height: 6px;
  flex-basis: 6px;
  box-shadow: none;
}

.topbar-divider {
  width: 1px;
  height: 26px;
  background: #e8ebf2;
}

.profile-button {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 4px 0 4px 3px;
  border: 0;
  color: #394357;
  background: transparent;
  cursor: pointer;
}

.profile-avatar {
  display: grid;
  width: 34px;
  height: 34px;
  place-items: center;
  border: 1px solid #e0e5f5;
  border-radius: 50%;
  color: #5263bf;
  background: #eff1ff;
  font-size: 13px;
  font-weight: 650;
}

.profile-name {
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.profile-chevron {
  width: 13px;
  color: #9aa3b3;
}

.page-container {
  margin: 8px;
  background: #fff;
  padding: 8px;
  height: calc(100% - 90px);
  overflow: auto;
}

.page-enter-active,
.page-leave-active {
  transition: opacity 130ms ease, transform 130ms ease;
}

.page-enter-from {
  opacity: 0;
  transform: translateY(5px);
}

.page-leave-to {
  opacity: 0;
  transform: translateY(-3px);
}

.sidebar-collapsed {
  --sidebar-width: 76px;
}

.sidebar-collapsed .sidebar {
  padding-right: 10px;
  padding-left: 10px;
}

.sidebar-collapsed .brand {
  justify-content: center;
  padding: 0;
}

.sidebar-collapsed .brand-copy,
.sidebar-collapsed .nav-caption,
.sidebar-collapsed .nav-label,
.sidebar-collapsed .active-indicator,
.sidebar-collapsed .status-copy,
.sidebar-collapsed .version-copy {
  display: none;
}

.sidebar-collapsed .nav-item {
  justify-content: center;
  padding: 0;
}

.sidebar-collapsed .system-status,
.sidebar-collapsed .sidebar-version {
  justify-content: center;
  padding-right: 0;
  padding-left: 0;
}

.sidebar-collapsed .system-status {
  min-height: 38px;
  border-color: transparent;
  background: transparent;
}



@keyframes backdrop-in {
  from { opacity: 0; }
  to { opacity: 1; }
}
</style>
