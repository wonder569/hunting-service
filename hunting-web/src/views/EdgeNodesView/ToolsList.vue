<template>
  <div class="tools-list">
    <div class="tools-head">
      <div class="tools-actions">
        <el-button :disabled="!nodeId" :loading="toolsLoading" @click="loadTools">刷新节点工具</el-button>
        <el-button
          type="primary"
          :disabled="!nodeId"
          :loading="syncing"
          @click="syncScriptsToNode"
        >
          同步脚本到节点
        </el-button>
      </div>
    </div>
    <el-tabs v-model="activeTab">
      <el-tab-pane label="节点已注册工具" name="node">
        <div class="pane-head">
          <span>节点实时返回的 MCP 工具：{{ nodeTools.length }} 个</span>
          <span v-if="toolsFetchedAt" class="muted">读取时间：{{ formatTime(toolsFetchedAt) }}</span>
        </div>
        <el-alert
          v-if="toolsError"
          type="error"
          :closable="false"
          show-icon
          :title="toolsError"
          class="tools-note"
        />
        <div v-if="toolsError" class="tools-error-hint">
          请确认节点进程已启动、节点 URL 指向节点根地址（默认 http://127.0.0.1:9011），且服务端保存的 API Key 与节点
          MCP_API_KEY 一致。
        </div>
        <el-table v-loading="toolsLoading" :data="nodeTools" border stripe style="width: 100%">
          <el-table-column type="expand">
            <template #default="{ row }">
              <pre class="tool-schema">{{ prettySchema(row.inputSchema) }}</pre>
            </template>
          </el-table-column>
          <el-table-column prop="name" label="工具名" min-width="170" />
          <el-table-column prop="title" label="标题" min-width="150" />
          <el-table-column prop="description" label="描述" min-width="240" show-overflow-tooltip />
          <el-table-column label="类型" width="100">
            <template #default="{ row }">
              <el-tag :type="row.system ? 'info' : 'success'" effect="plain">
                {{ row.system ? '系统工具' : '脚本工具' }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="工具脚本库" name="scripts">
        <div class="script-toolbar">
          <el-input
            v-model="titleFilter"
            clearable
            placeholder="脚本标题"
            style="width: 200px"
            @keyup.enter="handleScriptQuery"
          />
          <el-select v-model="activatedFilter" clearable placeholder="状态" style="width: 120px">
            <el-option label="启用" value="Y" />
            <el-option label="停用" value="N" />
          </el-select>
          <el-select v-model="groupFilter" clearable placeholder="分组" aria-label="筛选分组" style="width: 140px">
            <el-option v-for="group in groovyScriptGroups" :key="group" :label="group" :value="group" />
          </el-select>
          <el-button type="primary" @click="handleScriptQuery">查询</el-button>
          <el-button @click="handleScriptReset">重置</el-button>
          <el-button type="primary" plain @click="openCreate">新建工具脚本</el-button>
          <el-button type="success" plain @click="openAiGenerate">AI 生成脚本</el-button>
        </div>
        <el-table v-loading="scriptsLoading" :data="scripts" border stripe style="width: 100%">
          <el-table-column prop="title" label="脚本标题" min-width="180" />
          <el-table-column prop="group" label="分组" width="110" />
          <el-table-column prop="version" label="版本" width="80" />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.activated === 'Y' ? 'success' : 'info'">
                {{ row.activated === 'Y' ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="MD5" width="110">
            <template #default="{ row }">{{ shortMd5(row.md5) }}</template>
          </el-table-column>
          <el-table-column prop="description" label="描述" min-width="220" show-overflow-tooltip />
          <el-table-column label="操作" width="250">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row.id)">编辑</el-button>
              <el-button link type="primary" @click="openEdit(row.id, true)">AI 修复</el-button>
              <el-button link type="primary" @click="toggleScript(row as GroovyScriptListItem)">
                {{ row.activated === 'Y' ? '停用' : '启用' }}
              </el-button>
              <el-button link type="danger" @click="removeScript(row as GroovyScriptListItem)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pagination-wrap">
          <el-pagination
            background
            layout="total, sizes, prev, pager, next"
            :total="scriptPageData.total"
            :page-size="scriptPageData.pageSize"
            :page-sizes="[10, 20, 50]"
            :current-page="scriptPageData.pageIndex"
            @current-change="handleScriptPageChange"
            @size-change="handleScriptSizeChange"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="960px" top="3vh" destroy-on-close>
      <div v-loading="dialogLoading">
        <AppForm ref="formRef" :form-items="formItems" :form-data="formData" />
        <div class="editor-label">Groovy 脚本 <span class="required">*</span></div>
        <GroovyCodeEditor
          v-model="scriptContent"
          height="420px"
          placeholder="在这里编写 Groovy 工具脚本..."
        />
      </div>
      <template #footer>
        <el-button :disabled="dialogLoading || saving || !scriptContent.trim()" @click="openAiRepair">AI 修复</el-button>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="dialogLoading" @click="submitScript">
          {{ editingId === null ? '创建' : '保存' }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="repairVisible"
      title="AI 修复工具脚本"
      width="min(860px, calc(100vw - 32px))"
      top="4vh"
      append-to-body
      destroy-on-close
      :close-on-click-modal="false"
      @close="repairRun++"
    >
      <div class="ai-dialog-body">
        <div class="muted script-hint">当前脚本和填写的上下文会发送给已配置的 AI 服务。请先脱敏，不要粘贴密钥、令牌或个人信息。</div>
        <el-form label-position="top" size="small" :disabled="repairLoading">
          <el-form-item label="调整目标" required>
            <el-input v-model="repairGoal" type="textarea" :rows="3" maxlength="4000" placeholder="例如：接口返回空列表时返回空结果，不抛异常" />
          </el-form-item>
          <div class="repair-columns">
            <el-form-item label="原始输入（选填）">
              <el-input v-model="repairInput" type="textarea" :rows="3" maxlength="20000" placeholder="粘贴触发问题的参数或 JSON" />
            </el-form-item>
            <el-form-item label="原始输出（选填）">
              <el-input v-model="repairOutput" type="textarea" :rows="3" maxlength="20000" placeholder="粘贴实际结果、报错或日志片段" />
            </el-form-item>
          </div>
        </el-form>
        <el-alert v-if="repairError" type="error" :closable="false" :title="repairError" show-icon />
        <el-alert v-if="repairedScript === repairSource" type="info" :closable="false" title="AI 返回的脚本与原文相同。可调整目标后重试。" />
        <template v-else-if="repairedScript">
          <div class="muted script-hint">预览前后对照。回填只更新编辑器，保存后才会同步到节点。</div>
          <div class="repair-columns">
            <section><div>原始脚本</div><pre class="tool-schema" tabindex="0" aria-label="原始脚本">{{ repairSource }}</pre></section>
            <section><div>修复建议</div><pre class="tool-schema" tabindex="0" aria-label="修复建议">{{ repairedScript }}</pre></section>
          </div>
        </template>
      </div>
      <template #footer>
        <el-button @click="repairVisible = false">取消</el-button>
        <el-button :type="canApplyRepair ? 'default' : 'primary'" :loading="repairLoading" :disabled="!repairGoal.trim()" @click="runAiRepair">
          {{ repairedScript ? '重新修复' : '开始修复' }}
        </el-button>
        <el-button v-if="canApplyRepair" type="primary" @click="applyAiRepair">回填编辑器</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="aiDialogVisible" title="AI 生成工具脚本" width="860px" top="4vh" destroy-on-close>
      <div v-loading="aiLoading" class="ai-dialog-body">
        <div class="muted script-hint">
          描述目标站点与要抓取/操作的内容，AI 会自动生成 Groovy 工具脚本（含 name/description/inputSchema/handler），
          生成后先落库为「停用」状态，审阅无误再启用。
        </div>
        <el-form label-position="top" size="small">
          <el-form-item label="需求描述 *">
            <el-input
              v-model="aiForm.requirement"
              type="textarea"
              :rows="5"
              placeholder="例如：打开 BOSS 直聘，搜索「Java 开发」关键词，抓取职位列表的标题、公司、薪资、链接"
            />
          </el-form-item>
          <el-form-item label="脚本标题（可选，AI 自动命名时留空）">
            <el-input v-model="aiForm.title" placeholder="留空由 AI 命名" />
          </el-form-item>
          <el-form-item label="描述（可选）">
            <el-input v-model="aiForm.description" placeholder="脚本用途说明" />
          </el-form-item>
          <el-form-item>
            <el-checkbox v-model="aiAutoProbe">生成前自动探测节点 DOM（需选择账号）</el-checkbox>
          </el-form-item>
          <template v-if="aiAutoProbe">
            <el-form-item label="探活账号 *">
              <el-select
                v-model="aiProbeAccountId"
                filterable
                clearable
                placeholder="选择账号（用于打开浏览器会话）"
                :loading="accountsLoading"
                style="width: 100%"
              >
                <el-option
                  v-for="acc in accounts"
                  :key="acc.id"
                  :label="`${acc.accountNumber}${acc.accountDesc ? ' · ' + acc.accountDesc : ''}`"
                  :value="acc.id"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="探针动作">
              <el-select v-model="aiProbeAction" style="width: 100%">
                <el-option label="snapshot · 精简 DOM 树" value="snapshot" />
                <el-option label="query · 按选择器查询" value="query" />
                <el-option label="inspect · 坐标命中测试" value="inspect" />
              </el-select>
            </el-form-item>
            <el-form-item v-if="aiProbeAction === 'query'" label="CSS 选择器">
              <el-input v-model="aiProbeSelector" placeholder="例如：.job-card" />
            </el-form-item>
          </template>
        </el-form>
        <el-alert
          v-if="aiError"
          type="error"
          :closable="false"
          show-icon
          :title="aiError"
          style="margin-top: 8px"
        />
      </div>
      <template #footer>
        <el-button @click="aiDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="aiLoading" @click="runAiGenerate">开始生成</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppForm from '@/components/AppForm.vue'
import GroovyCodeEditor from '@/components/GroovyCodeEditor.vue'
import type { FormItem, PageData } from '@/components/types'
import { getApiErrorMessage } from '@/services/crud'
import type { EdgeNode } from '@/services/edgeNodes'
import { queryNodeTools, syncNodeTools, type NodeToolItem } from '@/services/edgeNodes'
import {
  createGroovyScript,
  deleteGroovyScript,
  getGroovyScript,
  groovyScriptGroups,
  queryGroovyScriptPage,
  toggleGroovyScript,
  updateGroovyScript,
  type GroovyScriptForm,
  type GroovyScriptListItem,
} from '@/services/groovyScripts'
import { probeAndGenerate, generateScript, repairScript, type AiProbeAndGenerateForm } from '@/services/ai'
import { queryAccountPage, type Account } from '@/services/accounts'

const props = defineProps<{ nodeInfo: Partial<EdgeNode> }>()

const nodeId = computed<number | undefined>(() =>
  typeof props.nodeInfo?.id === 'number' ? props.nodeInfo.id : undefined,
)

const activeTab = ref<'node' | 'scripts'>('node')
const nodeTools = ref<NodeToolItem[]>([])
const toolsLoading = ref(false)
const toolsError = ref('')
const toolsFetchedAt = ref('')
const syncing = ref(false)

const scripts = ref<GroovyScriptListItem[]>([])
const scriptsLoading = ref(false)
const scriptPageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const titleFilter = ref('')
const activatedFilter = ref('')
const groupFilter = ref('')

const dialogVisible = ref(false)
const dialogLoading = ref(false)
const saving = ref(false)
const editingId = ref<number | null>(null)
const formRef = ref()
const formData = ref<GroovyScriptForm>(emptyForm())
const scriptContent = ref('')
const dialogTitle = computed(() => (editingId.value === null ? '新建工具脚本' : '编辑工具脚本'))

const repairVisible = ref(false)
const repairLoading = ref(false)
const repairGoal = ref('')
const repairInput = ref('')
const repairOutput = ref('')
const repairSource = ref('')
const repairedScript = ref('')
const repairError = ref('')
const canApplyRepair = computed(() => !!repairedScript.value && repairedScript.value !== repairSource.value)
let repairRun = 0
let editRun = 0

watch([repairGoal, repairInput, repairOutput], () => {
  repairedScript.value = ''
  repairError.value = ''
})

const aiDialogVisible = ref(false)
const aiLoading = ref(false)
const aiError = ref('')
const aiForm = reactive<AiProbeAndGenerateForm>({
  requirement: '',
  title: '',
  description: '',
  action: 'snapshot',
})
const aiAutoProbe = ref(false)
const aiProbeAccountId = ref<number | undefined>(undefined)
const aiProbeAction = ref<'snapshot' | 'query' | 'inspect'>('snapshot')
const aiProbeSelector = ref('')
const accounts = ref<Account[]>([])
const accountsLoading = ref(false)

const formItems: FormItem[] = [
  { prop: 'title', label: '脚本标题', type: 'input', col: 16, required: true, placeholder: '例如：BOSS 关键词搜索' },
  { prop: 'version', label: '版本号', type: 'input', col: 8, required: true, placeholder: '1.0' },
  {
    prop: 'activated',
    label: '状态',
    type: 'select',
    col: 12,
    required: true,
    options: [
      { label: '启用', value: 'Y' },
      { label: '停用', value: 'N' },
    ],
  },
  {
    prop: 'group',
    label: '分组',
    type: 'select',
    col: 12,
    required: true,
    options: groovyScriptGroups.map((group) => ({ label: group, value: group })),
  },
  { prop: 'description', label: '描述', type: 'textarea', rows: 2, row: true },
]

function defaultScript() {
  const suffix = Date.now().toString().slice(-6)
  return `return [
    name: 'new-tool-${suffix}',
    description: '新节点工具',
    inputSchema: [
        type: 'object',
        properties: [
            keyword: [type: 'string', description: '关键词']
        ],
        required: ['keyword']
    ],
    handler: { Map args ->
        return [ok: true, data: [keyword: args.keyword]]
    }
]`
}

function emptyForm(): GroovyScriptForm {
  return {
    title: '',
    description: '',
    group: '其他',
    version: '1.0',
    activated: 'Y',
  }
}

watch(
  nodeId,
  (id) => {
    nodeTools.value = []
    toolsError.value = ''
    toolsFetchedAt.value = ''
    scripts.value = []
    scriptPageData.total = 0
    if (id === undefined) return
    activeTab.value = 'node'
    void loadTools()
    void loadScripts(1)
  },
  { immediate: true },
)

async function loadTools() {
  if (nodeId.value === undefined) return
  toolsLoading.value = true
  toolsError.value = ''
  try {
    const res = await queryNodeTools(nodeId.value)
    nodeTools.value = res.data.tools
    toolsFetchedAt.value = res.data.fetchedAt || ''
  } catch (error) {
    nodeTools.value = []
    toolsFetchedAt.value = ''
    toolsError.value = getApiErrorMessage(error, '读取节点工具失败')
  } finally {
    toolsLoading.value = false
  }
}

async function loadScripts(pageIndex = scriptPageData.pageIndex) {
  scriptsLoading.value = true
  try {
    const res = await queryGroovyScriptPage({
      title: titleFilter.value || undefined,
      activated: activatedFilter.value || undefined,
      group: groupFilter.value || undefined,
      pageIndex,
      pageSize: scriptPageData.pageSize,
    })
    scripts.value = res.data.items
    scriptPageData.total = res.data.total
    scriptPageData.pageIndex = res.data.page
    scriptPageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '工具脚本加载失败'))
  } finally {
    scriptsLoading.value = false
  }
}

function handleScriptQuery() {
  scriptPageData.pageIndex = 1
  void loadScripts(1)
}

function handleScriptReset() {
  titleFilter.value = ''
  activatedFilter.value = ''
  groupFilter.value = ''
  scriptPageData.pageIndex = 1
  void loadScripts(1)
}

function handleScriptPageChange(page: number) {
  scriptPageData.pageIndex = page
  void loadScripts(page)
}

function handleScriptSizeChange(size: number) {
  scriptPageData.pageSize = size
  scriptPageData.pageIndex = 1
  void loadScripts(1)
}

function openCreate() {
  editRun++
  editingId.value = null
  dialogLoading.value = false
  formData.value = emptyForm()
  scriptContent.value = defaultScript()
  dialogVisible.value = true
}

async function openEdit(id: number, startRepair = false) {
  if (typeof id !== 'number') return
  const run = ++editRun
  editingId.value = id
  formData.value = emptyForm()
  scriptContent.value = ''
  dialogVisible.value = true
  dialogLoading.value = true
  try {
    const res = await getGroovyScript(id)
    if (run !== editRun || !dialogVisible.value) return
    formData.value = {
      title: res.data.title,
      description: res.data.description ?? '',
      group: res.data.group,
      version: res.data.version ?? '1.0',
      activated: res.data.activated ?? 'Y',
    }
    scriptContent.value = res.data.scriptContent ?? ''
  } catch (error) {
    if (run !== editRun || !dialogVisible.value) return
    dialogVisible.value = false
    ElMessage.error(getApiErrorMessage(error, '工具脚本详情加载失败'))
  } finally {
    if (run === editRun) dialogLoading.value = false
  }
  if (run === editRun && startRepair && dialogVisible.value) openAiRepair()
}

function openAiRepair() {
  if (!scriptContent.value.trim()) {
    ElMessage.warning('先填写待修复的脚本正文')
    return
  }
  repairRun++
  repairSource.value = scriptContent.value
  repairGoal.value = ''
  repairInput.value = ''
  repairOutput.value = ''
  repairedScript.value = ''
  repairError.value = ''
  repairLoading.value = false
  repairVisible.value = true
}

async function runAiRepair() {
  const goal = repairGoal.value.trim()
  if (!goal || repairLoading.value) return
  const run = ++repairRun
  repairLoading.value = true
  repairedScript.value = ''
  repairError.value = ''
  try {
    const { data } = await repairScript({
      goal,
      scriptContent: repairSource.value,
      originalInput: repairInput.value || undefined,
      originalOutput: repairOutput.value || undefined,
    })
    if (run === repairRun && repairVisible.value) repairedScript.value = data.scriptContent
  } catch (error) {
    if (run === repairRun && repairVisible.value) repairError.value = getApiErrorMessage(error, 'AI 修复失败')
  } finally {
    if (run === repairRun) repairLoading.value = false
  }
}

function applyAiRepair() {
  if (!dialogVisible.value || !canApplyRepair.value) return
  if (scriptContent.value !== repairSource.value) {
    repairError.value = '脚本已变更，请关闭修复窗口后基于当前内容重试。'
    return
  }
  scriptContent.value = repairedScript.value
  repairVisible.value = false
  ElMessage.success('已回填编辑器，请审阅后手动保存')
}

async function submitScript() {
  const data = await formRef.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  const form = data as GroovyScriptForm
  if (!scriptContent.value.trim()) {
    ElMessage.warning('Groovy 脚本正文不能为空')
    return
  }
  const payload: GroovyScriptForm = {
    title: form.title,
    description: form.description ?? '',
    group: form.group,
    version: form.version ?? '1.0',
    activated: form.activated ?? 'Y',
    scriptContent: scriptContent.value,
  }
  saving.value = true
  try {
    if (editingId.value === null) {
      await createGroovyScript(payload)
      ElMessage.success('工具脚本已创建，后台正在同步到节点')
    } else {
      await updateGroovyScript(editingId.value, payload)
      ElMessage.success('工具脚本已保存，后台正在同步到节点')
    }
    dialogVisible.value = false
    await loadScripts(scriptPageData.pageIndex)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  } finally {
    saving.value = false
  }
}

async function toggleScript(row: GroovyScriptListItem) {
  if (typeof row.id !== 'number') return
  try {
    await toggleGroovyScript(row.id)
    ElMessage.success(row.activated === 'Y' ? '工具脚本已停用' : '工具脚本已启用')
    await loadScripts(scriptPageData.pageIndex)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeScript(row: GroovyScriptListItem) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除工具脚本“${row.title}”吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteGroovyScript(row.id)
    ElMessage.success('工具脚本已删除')
    await loadScripts(scriptPageData.pageIndex)
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(getApiErrorMessage(error))
  }
}

function openAiGenerate() {
  aiForm.requirement = ''
  aiForm.title = ''
  aiForm.description = ''
  aiAutoProbe.value = false
  aiProbeAccountId.value = undefined
  aiProbeAction.value = 'snapshot'
  aiProbeSelector.value = ''
  aiError.value = ''
  aiDialogVisible.value = true
  if (accounts.value.length === 0) void loadAccounts()
}

async function loadAccounts() {
  accountsLoading.value = true
  try {
    const res = await queryAccountPage({ pageSize: 200 })
    accounts.value = res.data.items
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '账号列表加载失败'))
  } finally {
    accountsLoading.value = false
  }
}

async function runAiGenerate() {
  if (!aiForm.requirement.trim()) {
    ElMessage.warning('请填写需求描述')
    return
  }
  if (aiAutoProbe.value && aiProbeAccountId.value === undefined) {
    ElMessage.warning('已勾选自动探测，请选择探活账号')
    return
  }
  if (aiAutoProbe.value && nodeId.value === undefined) {
    ElMessage.warning('当前未选择节点，无法自动探测')
    return
  }

  const payload: AiProbeAndGenerateForm = {
    requirement: aiForm.requirement.trim(),
    title: (aiForm.title ?? '').trim() || undefined,
    description: (aiForm.description ?? '').trim() || undefined,
  }
  if (aiAutoProbe.value) {
    payload.nodeId = nodeId.value!
    payload.accountId = aiProbeAccountId.value
    payload.action = aiProbeAction.value
    if (aiProbeAction.value === 'query' && aiProbeSelector.value.trim()) {
      payload.selector = aiProbeSelector.value.trim()
    }
  }

  aiLoading.value = true
  aiError.value = ''
  try {
    let result
    if (aiAutoProbe.value) {
      result = await probeAndGenerate(payload)
    } else {
      result = await generateScript(payload)
    }
    const data = result.data
    aiDialogVisible.value = false
    await loadScripts(scriptPageData.pageIndex)
    try {
      await ElMessageBox.confirm(
        `AI 已生成脚本「${data.title}」并落库（停用状态）。是否打开编辑器查看/调整？`,
        '生成完成',
        { confirmButtonText: '查看脚本', cancelButtonText: '稍后处理', type: 'success' },
      )
      await openEdit(data.id)
    } catch {
      // 用户选择「稍后处理」
    }
  } catch (error) {
    aiError.value = getApiErrorMessage(error, 'AI 生成失败')
  } finally {
    aiLoading.value = false
  }
}

async function syncScriptsToNode() {
  if (nodeId.value === undefined) return
  syncing.value = true
  try {
    const res = await syncNodeTools(nodeId.value)
    if (res.data.success) {
      ElMessage.success(res.data.message || '工具脚本已同步到节点')
    } else {
      ElMessage.error(res.data.message || '工具脚本同步失败')
    }
    await loadTools()
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '工具脚本同步失败'))
  } finally {
    syncing.value = false
  }
}

function prettySchema(schema: Record<string, unknown> | null | undefined) {
  if (schema === null || schema === undefined) return '（该工具未定义参数）'
  try {
    return JSON.stringify(schema, null, 2)
  } catch {
    return String(schema)
  }
}

function shortMd5(value?: string | null) {
  return value ? value.slice(0, 10) : '—'
}

function formatTime(value?: string) {
  if (!value) return ''
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}
</script>

<style scoped>
.tools-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.tools-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
}

.tools-title {
  font-size: 16px;
  font-weight: 600;
  color: #273043;
}

.tools-subtitle {
  margin-top: 4px;
  color: #8a93a6;
  font-size: 12px;
  word-break: break-all;
}

.tools-actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.tools-note {
  margin-bottom: 4px;
}

.tools-error-hint {
  margin-bottom: 10px;
  color: #b45309;
  font-size: 12px;
  line-height: 1.6;
}

.pane-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  color: #5b6477;
  font-size: 13px;
}

.muted {
  color: #8a93a6;
  font-size: 12px;
}

.tool-schema {
  margin: 0;
  padding: 10px 14px;
  max-height: 260px;
  overflow: auto;
  background: #f7f8fa;
  border-radius: 4px;
  color: #344054;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-word;
}

.script-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.script-hint {
  margin-bottom: 12px;
  line-height: 1.6;
}

.editor-label {
  margin: 14px 0 8px;
  color: #606266;
  font-size: 14px;
}

.editor-label .required {
  margin-left: 2px;
  color: var(--el-color-danger);
}

.pagination-wrap {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.repair-columns {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr));
  gap: 12px;
}

.repair-columns section {
  min-width: 0;
}

.repair-columns .tool-schema {
  margin-top: 4px;
  white-space: pre;
}

.ai-dialog-body :deep(.el-form-item) {
  margin-bottom: 12px;
}

.ai-dialog-body :deep(.el-form-item__label) {
  line-height: 1.4;
  margin-bottom: 4px;
}
</style>
