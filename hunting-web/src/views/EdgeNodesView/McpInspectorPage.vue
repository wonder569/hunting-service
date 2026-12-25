<template>
  <main class="inspector-page" v-loading="loading">
    <header class="page-header">
      <div>
        <h1>MCP Inspector <span v-if="node">· {{ node.nodeName }}</span></h1>
        <p>{{ node ? `节点 #${node.id} · ${node.nodeUrl}` : '独立节点调试工作台' }}</p>
      </div>
      <el-button size="small" @click="router.push('/edge-nodes')">节点管理</el-button>
    </header>
    <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <template v-if="node">
      <el-alert v-if="toolsError" type="warning" :title="toolsError" :closable="false" show-icon />
      <McpInspector :key="node.id" :node-id="node.id" :tools="tools" :active="true" />
    </template>
  </main>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getEdgeNode, queryNodeTools, type EdgeNode, type NodeToolItem } from '@/services/edgeNodes'
import { getApiErrorMessage } from '@/services/crud'
import McpInspector from './McpInspector.vue'

const route = useRoute()
const router = useRouter()
const node = ref<EdgeNode>()
const tools = ref<NodeToolItem[]>([])
const loading = ref(false)
const error = ref('')
const toolsError = ref('')
const previousTitle = document.title

watch(() => route.params.nodeId, async (value, _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  node.value = undefined
  tools.value = []
  error.value = ''
  toolsError.value = ''
  loading.value = false
  document.title = 'MCP Inspector'
  const id = typeof value === 'string' && /^[1-9]\d*$/.test(value) ? Number(value) : NaN
  if (!Number.isSafeInteger(id) || id > 2_147_483_647) {
    error.value = '节点 ID 无效，请从节点管理页面打开调试台。'
    return
  }
  loading.value = true
  try {
    const { data } = await getEdgeNode(id)
    if (stale) return
    node.value = data
    document.title = `MCP Inspector · ${data.nodeName}`
  } catch (cause) {
    if (!stale) error.value = getApiErrorMessage(cause, '读取节点信息失败')
    return
  } finally {
    if (!stale) loading.value = false
  }
  try {
    const { data } = await queryNodeTools(id)
    if (!stale) tools.value = data.tools
  } catch (cause) {
    if (!stale) toolsError.value = getApiErrorMessage(cause, '预加载工具失败，可使用调试台的 tools/list 继续排查')
  }
}, { immediate: true })

onBeforeUnmount(() => { document.title = previousTitle })
</script>

<style scoped>
.inspector-page { min-height: 100vh; box-sizing: border-box; padding: 12px 20px; background: var(--el-bg-color); display: flex; flex-direction: column; gap: 12px; }
.page-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding-bottom: 10px; border-bottom: 1px solid var(--el-border-color-lighter); }
h1 { margin: 0; font-size: 18px; color: var(--el-text-color-primary); }
h1 span { font-weight: 400; }
p { margin: 2px 0 0; font-size: 12px; color: var(--el-text-color-secondary); overflow-wrap: anywhere; }
@media (max-width: 768px) { .inspector-page { padding: 10px; } .page-header { align-items: flex-start; } h1 { font-size: 16px; } }
</style>
