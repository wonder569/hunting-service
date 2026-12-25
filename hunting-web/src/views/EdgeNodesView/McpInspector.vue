<template>
  <section class="inspector" aria-label="MCP Inspector 调试台">
    <div class="inspector-toolbar">
      <el-alert type="warning" :closable="false" show-icon title="调试请求会在当前节点真实执行，工具调用可能产生外部副作用；失败时不会自动重试。" />
      <div class="quick-actions">
        <el-button size="small" :disabled="busy" @click="prepare('server/discover')">发现能力</el-button>
        <el-button size="small" :disabled="busy || !nodeId" @click="refreshTools">刷新工具列表</el-button>
        <el-button size="small" :disabled="busy" @click="prepare('resources/list')">列出资源</el-button>
        <el-button size="small" :disabled="busy" @click="prepare('resources/templates/list')">资源模板</el-button>
        <el-button size="small" :disabled="busy" @click="prepare('prompts/list')">列出提示词</el-button>
      </div>
    </div>
    <div class="inspector-grid">
      <div class="request-pane">
        <div class="section-title">请求配置</div>
        <el-form label-position="top" size="small">
          <el-form-item label="MCP 方法">
            <el-select v-model="method" :disabled="busy" @change="prepare" aria-label="MCP 方法">
              <el-option v-for="item in methods" :key="item" :label="item" :value="item" />
            </el-select>
          </el-form-item>
          <el-form-item :label="`选择节点工具（${availableTools.length} 个）`">
            <el-select v-model="selectedTool" filterable clearable :disabled="busy" placeholder="搜索工具名称或标题，选择后准备调用" @change="selectTool" aria-label="选择节点工具" no-data-text="暂无已注册工具，请刷新列表或检查脚本同步">
              <el-option v-for="tool in availableTools" :key="tool.name" :label="tool.title ? `${tool.name} · ${tool.title}` : tool.name" :value="tool.name" />
            </el-select>
            <div v-if="toolDescription" class="hint">{{ toolDescription }}</div>
            <div class="hint">选择工具会切换到 tools/call，不会自动执行；自定义脚本须先启用并同步到当前节点。</div>
          </el-form-item>
          <el-form-item label="params · JSON 对象">
            <el-input v-model="paramsText" type="textarea" :rows="6" :disabled="busy" spellcheck="false" aria-label="请求参数 JSON" class="json-input" />
          </el-form-item>
          <el-form-item>
            <el-checkbox v-model="tasksEnabled" :disabled="busy">声明 Tasks 扩展能力</el-checkbox>
            <div class="hint">工具可能返回普通结果或 task；输入能力须在下方明确声明。</div>
          </el-form-item>
          <el-collapse><el-collapse-item title="客户端能力 · JSON" name="capabilities">
            <el-input v-model="capabilitiesText" type="textarea" :rows="3" :disabled="busy" aria-label="客户端能力 JSON" class="json-input" />
            <div class="hint">不自动执行 sampling、elicitation 或 roots 请求；请检查 inputRequests 后手动答复。</div>
          </el-collapse-item></el-collapse>
        </el-form>
        <div class="send-actions">
          <el-button type="primary" size="small" :loading="busy" :disabled="!nodeId" @click="send">发送请求</el-button>
          <el-button v-if="busy" size="small" @click="stopWaiting">停止等待</el-button>
          <span class="hint">密钥与路由头由服务端注入</span>
        </div>
        <el-alert v-if="error" type="error" :closable="false" :title="error" show-icon />
      </div>
      <div class="response-pane" aria-live="polite">
        <div class="section-title">响应与任务</div>
        <div v-if="taskId" class="task-panel">
          <div class="task-title"><strong>当前任务</strong><el-tag :type="taskTag" size="small">{{ taskStatus || '未查询' }}</el-tag></div>
          <code>{{ taskId }}</code>
          <div class="task-actions">
            <el-button size="small" :disabled="busy" @click="runTask('tasks/get')">查询状态</el-button>
            <el-button size="small" :disabled="busy" @click="prepareTaskInput">答复输入</el-button>
            <el-button size="small" type="danger" plain :disabled="busy || terminal" @click="cancelTask">请求取消</el-button>
          </div>
          <el-checkbox v-model="autoPoll" :disabled="terminal">自动轮询（离开或关闭此页面即停止）</el-checkbox>
          <div v-if="taskStatus === 'input_required'" class="hint">需要客户端输入，请核实下方 inputRequests，再编辑 tasks/update 参数。</div>
        </div>
        <div v-if="!exchange" class="empty-state">选择方法并发送请求，在这里查看原始 JSON-RPC 响应。</div>
        <template v-else>
          <div class="response-meta"><el-tag :type="exchange.response.error ? 'danger' : 'success'">{{ exchange.response.error ? '协议错误' : '已响应' }}</el-tag><span>HTTP {{ exchange.status }} · {{ exchange.durationMs }} ms</span></div>
          <pre class="json-output" tabindex="0" aria-label="原始响应">{{ pretty(exchange.response) }}</pre>
          <el-collapse><el-collapse-item title="实际发送的请求（不含密钥）" name="request"><pre class="json-output">{{ pretty(exchange.request) }}</pre></el-collapse-item></el-collapse>
        </template>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { inspectNode, type InspectorExchange, type NodeToolItem } from '@/services/edgeNodes'
import { getApiErrorMessage } from '@/services/crud'

const props = defineProps<{ nodeId?: number; tools: NodeToolItem[]; active: boolean }>()
const methods = ['server/discover', 'tools/list', 'tools/call', 'resources/list', 'resources/templates/list', 'resources/read', 'prompts/list', 'prompts/get', 'tasks/get', 'tasks/update', 'tasks/cancel']
const method = ref('server/discover')
const paramsText = ref('{}')
const capabilitiesText = ref('{}')
const tasksEnabled = ref(true)
const selectedTool = ref('')
const discoveredTools = ref<NodeToolItem[]>()
const availableTools = computed(() => discoveredTools.value ?? props.tools)
const toolDescription = computed(() => availableTools.value.find(t => t.name === selectedTool.value)?.description)
const busy = ref(false)
const error = ref('')
const exchange = ref<InspectorExchange>()
const taskId = ref('')
const taskStatus = ref('')
const inputRequests = ref<Record<string, unknown>>({})
const pollInterval = ref(1000)
const autoPoll = ref(false)
const terminal = computed(() => ['completed', 'failed', 'cancelled'].includes(taskStatus.value))
const taskTag = computed(() => taskStatus.value === 'completed' ? 'success' : taskStatus.value === 'failed' ? 'danger' : 'info')
let controller: AbortController | undefined
let timer: ReturnType<typeof setTimeout> | undefined
let generation = 0
const pretty = (value: unknown) => JSON.stringify(value, null, 2)

function objectJson(text: string, label: string): Record<string, unknown> {
  const value: unknown = JSON.parse(text)
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(`${label}必须是 JSON 对象`)
  return value as Record<string, unknown>
}
function prepare(value: string) {
  method.value = value
  error.value = ''
  const params: Record<string, unknown> = value.startsWith('tasks/') ? { taskId: taskId.value } : {}
  if (value === 'tools/call') Object.assign(params, { name: selectedTool.value, arguments: {} })
  if (value === 'resources/read') params.uri = ''
  if (value === 'prompts/get') Object.assign(params, { name: '', arguments: {} })
  if (value === 'tasks/update') params.inputResponses = {}
  paramsText.value = pretty(params)
}
function sample(schema: Record<string, unknown>): unknown {
  if (schema.default !== undefined) return schema.default
  if (Array.isArray(schema.enum)) return schema.enum[0]
  if (schema.type === 'boolean') return false
  if (schema.type === 'number' || schema.type === 'integer') return 0
  if (schema.type === 'array') return []
  if (schema.type === 'object') return {}
  return ''
}
async function refreshTools() {
  try { await execute('tools/list', {}, capabilities()) }
  catch (cause) { error.value = cause instanceof Error ? cause.message : '客户端能力无效' }
}
function selectTool(name: string) {
  if (!name) {
    if (method.value === 'tools/call') prepare('tools/call')
    return
  }
  prepare('tools/call')
  const schema = availableTools.value.find(t => t.name === name)?.inputSchema
  const fields = schema?.properties as Record<string, Record<string, unknown>> | undefined
  paramsText.value = pretty({ name, arguments: Object.fromEntries(Object.entries(fields || {}).map(([key, field]) => [key, sample(field)])) })
}
async function send() {
  try {
    const params = objectJson(paramsText.value, 'params ')
    const caps = capabilities()
    if (method.value === 'tasks/cancel') {
      await ElMessageBox.confirm('取消是协作式的，不保证任务立即停止或撤销已发生的操作。是否发送？', '确认取消', { type: 'warning' })
    } else if (method.value === 'tools/call') {
      await ElMessageBox.confirm('此请求会在节点真实执行工具。请确认参数及账号、渠道正确。', '执行工具', { type: 'warning' })
    }
    await execute(method.value, params, caps)
  } catch (cause) {
    if (cause === 'cancel' || cause === 'close') return
    error.value = cause instanceof Error ? cause.message : '请求参数无效'
  }
}
function capabilities() {
  const caps = objectJson(capabilitiesText.value, '客户端能力')
  const extensions = caps.extensions
  if (extensions !== undefined && (!extensions || typeof extensions !== 'object' || Array.isArray(extensions))) throw new Error('extensions 必须是对象')
  if (tasksEnabled.value) caps.extensions = { ...(extensions as Record<string, unknown> || {}), 'io.modelcontextprotocol/tasks': {} }
  else if (extensions) delete (extensions as Record<string, unknown>)['io.modelcontextprotocol/tasks']
  return caps
}
async function execute(requestMethod: string, params: Record<string, unknown>, caps: Record<string, unknown>) {
  if (busy.value || !props.nodeId) return
  clearTimeout(timer)
  const current = generation
  const requestController = new AbortController()
  controller = requestController
  busy.value = true
  error.value = ''
  try {
    const { data } = await inspectNode(props.nodeId, requestMethod, params, caps, requestController.signal)
    if (current !== generation) return
    exchange.value = data
    const result = data.response.result
    if (requestMethod === 'tools/list' && Array.isArray(result?.tools)) discoveredTools.value = result.tools as NodeToolItem[]
    if (requestMethod === 'tools/call' && result?.resultType !== 'task') {
      autoPoll.value = false
      taskId.value = ''; taskStatus.value = ''; inputRequests.value = {}
    }
    if (result && typeof result.taskId === 'string') {
      if (taskId.value !== result.taskId) inputRequests.value = {}
      taskId.value = result.taskId
      taskStatus.value = String(result.status || '')
      inputRequests.value = (result.inputRequests || {}) as Record<string, unknown>
      if (typeof result.pollIntervalMs === 'number' && Number.isFinite(result.pollIntervalMs)) pollInterval.value = Math.min(2_147_483_647, Math.max(500, result.pollIntervalMs))
      if (terminal.value) autoPoll.value = false
    }
    if (data.response.error) autoPoll.value = false
  } catch (cause) {
    if (current === generation) {
      error.value = requestController.signal.aborted ? '已停止等待；节点可能仍在执行，请勿盲目重试。' : getApiErrorMessage(cause, '调试请求失败，执行状态可能未知')
      autoPoll.value = false
    }
  } finally {
    if (current === generation) { busy.value = false; schedulePoll() }
  }
}
function schedulePoll() {
  clearTimeout(timer)
  if (autoPoll.value && props.active && taskId.value && !terminal.value && !busy.value) {
    timer = setTimeout(() => { void runTask('tasks/get') }, pollInterval.value)
  }
}
async function runTask(value: string) {
  try { await execute(value, { taskId: taskId.value }, capabilities()) }
  catch (cause) { error.value = cause instanceof Error ? cause.message : '客户端能力无效'; autoPoll.value = false }
}
function prepareTaskInput() {
  prepare('tasks/update')
  paramsText.value = pretty({ taskId: taskId.value, inputResponses: Object.fromEntries(Object.keys(inputRequests.value).map(key => [key, {}])) })
}
async function cancelTask() { prepare('tasks/cancel'); await send() }
function stopWaiting() { autoPoll.value = false; clearTimeout(timer); controller?.abort() }
watch(autoPoll, schedulePoll)
watch(() => props.active, active => { if (!active) stopWaiting(); else schedulePoll() })
watch(() => props.nodeId, () => {
  generation++; controller?.abort(); clearTimeout(timer); busy.value = false
  autoPoll.value = false; taskId.value = ''; taskStatus.value = ''; inputRequests.value = {}
  exchange.value = undefined; error.value = ''; discoveredTools.value = undefined; selectedTool.value = ''
  prepare('server/discover')
})
onBeforeUnmount(() => { generation++; controller?.abort(); clearTimeout(timer) })
</script>

<style scoped>
.inspector { display: flex; flex-direction: column; gap: 10px; color: var(--el-text-color-primary); height: calc(100vh - 120px); min-height: 420px; }
.inspector-toolbar { display: flex; align-items: center; gap: 10px; }
.inspector-toolbar :deep(.el-alert) { flex: 1; padding: 4px 12px; }
.inspector-toolbar :deep(.el-alert__title) { font-size: 12px; line-height: 1.4; }
.quick-actions, .send-actions, .task-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; flex-shrink: 0; }
.quick-actions :deep(.el-button), .send-actions :deep(.el-button), .task-actions :deep(.el-button) { margin-left: 0; }
.inspector-grid { display: grid; grid-template-columns: minmax(240px, 0.9fr) minmax(320px, 1.1fr); border: 1px solid var(--el-border-color); border-radius: 6px; overflow: hidden; flex: 1; min-height: 0; }
.request-pane, .response-pane { padding: 10px 12px; min-width: 0; overflow-y: auto; }
.request-pane { border-right: 1px solid var(--el-border-color); }
.response-pane { background: var(--el-fill-color-lighter); display: flex; flex-direction: column; }
.section-title { font-size: 13px; font-weight: 600; margin-bottom: 8px; }
.request-pane :deep(.el-form-item) { margin-bottom: 8px; }
.request-pane :deep(.el-form-item__label) { margin-bottom: 2px; line-height: 1.3; font-size: 12px; }
.send-actions { margin: 2px 0; }
.json-input :deep(textarea), .json-output, .task-panel code { font-family: Consolas, monospace; font-size: 12px; }
.json-output { background: var(--el-bg-color); padding: 10px; border: 1px solid var(--el-border-color-lighter); border-radius: 4px; max-height: none; flex: 1; min-height: 60px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.45; }
.response-meta { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 6px; }
.empty-state { padding: 28px 15px; text-align: center; color: var(--el-text-color-secondary); line-height: 1.6; }
.task-panel { padding: 8px 10px; margin-bottom: 8px; border: 1px solid var(--el-color-primary-light-7); border-radius: 4px; background: var(--el-color-primary-light-9); }
.task-panel code { display: block; overflow-wrap: anywhere; margin: 6px 0; }
.task-actions { margin-bottom: 4px; }
.task-title { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.hint { margin: 4px 0 0; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; }
@media (max-width: 1000px) { .inspector { height: auto; } .inspector-grid { grid-template-columns: 1fr; overflow: visible; } .request-pane, .response-pane { overflow: visible; } .request-pane { border-right: 0; border-bottom: 1px solid var(--el-border-color); } .inspector-toolbar { flex-direction: column; align-items: stretch; } }
</style>
