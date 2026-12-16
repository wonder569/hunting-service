<template>
  <AppPage>
    <AppForm :form-items="queryForm" :form-data="queryParams" inline>
      <template #btn="scope">
        <el-button @click="handleQuerySubmit(scope)" type="primary">查询</el-button>
        <el-button @click="handleQueryReset(scope)">重置</el-button>
      </template>
    </AppForm>
    <AppTable
      :table-columns="tableColumn"
      :table-data="tableData"
      :page-data="pageData"
      :loading="loading"
      @page-change="handlePageChange"
      @size-change="handleSizeChange"
    >
      <template #tools>
        <el-button type="primary" @click="openCreate">新建定时任务</el-button>
      </template>
      <template #actions="{ row }">
        <el-button link type="primary" @click="openEdit(row as ScheduledTask)">编辑</el-button>
        <el-button link type="success" @click="runTask(row as ScheduledTask)">执行</el-button>
        <el-button link type="primary" @click="toggleTask(row as ScheduledTask)">
          {{ (row as ScheduledTask).enabled ? '停用' : '启用' }}
        </el-button>
        <el-button link type="primary" @click="openLogs(row as ScheduledTask)">日志</el-button>
        <el-button link type="danger" @click="removeTask(row as ScheduledTask)">删除</el-button>
      </template>
    </AppTable>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="960px" top="3vh" destroy-on-close>
      <AppForm ref="refForm" :form-items="formItem" :form-data="initFormData" />
      <div class="editor-label">Groovy 脚本 <span class="required">*</span></div>
      <div class="script-hint">
        可用变量：params、task、out、services；mcp / mcpClient / mcpClients（节点 MCP 客户端）；
        mcpServer（MCP Server 资源管理）；taskResults / taskResult（寻人任务结果读写）。
        脚本最后需要 return 执行结果。
      </div>
      <GroovyCodeEditor
        v-model="scriptContent"
        height="400px"
        placeholder="out.println(...)&#10;return [ok: true]"
      />
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitData">
          {{ editingId === null ? '创建' : '保存' }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="logsVisible" :title="logsTitle" width="900px">
      <el-table v-loading="logsLoading" :data="logTableData" border stripe>
        <el-table-column prop="triggerType" label="触发" width="90" />
        <el-table-column prop="status" label="状态" width="90" />
        <el-table-column prop="startedAt" label="开始时间" width="180">
          <template #default="{ row }">{{ formatTime(row.startedAt) }}</template>
        </el-table-column>
        <el-table-column prop="durationMs" label="耗时(ms)" width="110" />
        <el-table-column prop="errorMessage" label="错误" min-width="220" show-overflow-tooltip />
        <el-table-column prop="output" label="输出" min-width="260" show-overflow-tooltip />
      </el-table>
      <el-pagination
        background
        layout="total, sizes, prev, pager, next"
        :total="logsPageData.total"
        :page-size="logsPageData.pageSize"
        :page-sizes="[10, 20, 50]"
        :current-page="logsPageData.pageIndex"
        @current-change="handleLogPageChange"
        @size-change="handleLogSizeChange"
      />
    </el-dialog>
  </AppPage>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppForm from '@/components/AppForm.vue'
import AppPage from '@/components/AppPage.vue'
import AppTable from '@/components/AppTable.vue'
import GroovyCodeEditor from '@/components/GroovyCodeEditor.vue'
import type { FormItem, PageData, TableColumn } from '@/components/types'
import { getApiErrorMessage, type PageQuery } from '@/services/crud'
import {
  createScheduledTask,
  deleteScheduledTask,
  queryScheduledTaskLogs,
  queryScheduledTaskPage,
  runScheduledTask,
  toggleScheduledTask,
  updateScheduledTask,
  type ScheduledTask,
  type ScheduledTaskForm,
  type ScheduledTaskLog,
} from '@/services/scheduledTasks'

const queryForm: FormItem[] = [
  { prop: 'title', type: 'input', label: '任务名称' },
]

const formItem: FormItem[] = [
  { prop: 'title', label: '任务名称', type: 'input', required: true, placeholder: '例如：候选人聊天巡检' },
  { prop: 'cronExpression', label: 'Cron 表达式', type: 'input', required: true, placeholder: '0 */5 * * * ?' },
  { prop: 'timeZone', label: '时区', type: 'input', required: true, placeholder: 'Asia/Shanghai' },
  {
    prop: 'enabled',
    label: '状态',
    type: 'select',
    required: true,
    options: [
      { label: '启用', value: true },
      { label: '停用', value: false },
    ],
  },
  { prop: 'paramsJson', label: '参数 JSON', type: 'textarea', rows: 4, wide: true, placeholder: '{}' },
]

const tableColumn: TableColumn[] = [
  { prop: 'title', label: '任务名称', minWidth: 180 },
  { prop: 'cronExpression', label: 'Cron 表达式', minWidth: 180 },
  { prop: 'timeZone', label: '时区', minWidth: 130 },
  { prop: 'enabled', label: '状态', minWidth: 90 },
  { prop: 'actions', label: '操作', minWidth: 280 },
]

type ScheduledTaskMetadata = Omit<ScheduledTaskForm, 'scriptContent'>

const refForm = ref()
const dialogVisible = ref(false)
const logsVisible = ref(false)
const saving = ref(false)
const loading = ref(false)
const logsLoading = ref(false)
const editingId = ref<number | null>(null)
const dialogTitle = computed(() => (editingId.value === null ? '新建定时任务' : '编辑定时任务'))
const logsTitle = ref('执行日志')
const logsTaskId = ref<number | null>(null)
const initFormData = ref<ScheduledTaskMetadata>(defaultForm())
const scriptContent = ref('')
const queryParams = reactive<PageQuery>({})
const pageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const logsPageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const tableData = ref<Record<string, unknown>[]>([])
const logTableData = ref<Record<string, unknown>[]>([])

function defaultScript() {
  return 'out.println("scheduled task executed at " + new Date())\nreturn [ok: true]'
}

function defaultForm(): ScheduledTaskMetadata {
  return {
    title: '',
    cronExpression: '0 */5 * * * ?',
    timeZone: 'Asia/Shanghai',
    enabled: false,
    paramsJson: '{}',
  }
}

async function queryPage(params: PageQuery = {}, pageIndex = 1, pageSize = 10) {
  loading.value = true
  try {
    const res = await queryScheduledTaskPage({ ...params, pageIndex, pageSize })
    tableData.value = res.data.items.map((item) => ({ ...item }) as Record<string, unknown>)
    pageData.total = res.data.total
    pageData.pageIndex = res.data.page
    pageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '定时任务加载失败'))
  } finally {
    loading.value = false
  }
}

async function handleQuerySubmit(scope: any) {
  const data = await scope.submitForm()
  Object.keys(queryParams).forEach((key) => delete queryParams[key])
  Object.assign(queryParams, data)
  void queryPage(queryParams, 1, pageData.pageSize)
}

function handleQueryReset(scope: any) {
  scope.resetForm()
  Object.keys(queryParams).forEach((key) => delete queryParams[key])
  void queryPage({}, 1, pageData.pageSize)
}

function handlePageChange(page: number) {
  pageData.pageIndex = page
  void queryPage(queryParams, page, pageData.pageSize)
}

function handleSizeChange(size: number) {
  pageData.pageSize = size
  pageData.pageIndex = 1
  void queryPage(queryParams, 1, size)
}

function openCreate() {
  editingId.value = null
  initFormData.value = defaultForm()
  scriptContent.value = defaultScript()
  dialogVisible.value = true
}

function openEdit(row: ScheduledTask) {
  if (typeof row.id !== 'number') return
  editingId.value = row.id
  initFormData.value = {
    title: row.title,
    cronExpression: row.cronExpression,
    timeZone: row.timeZone,
    enabled: row.enabled,
    paramsJson: row.paramsJson ?? '{}',
  }
  scriptContent.value = row.scriptContent ?? ''
  dialogVisible.value = true
}

async function submitData() {
  const data = await refForm.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  const metadata = data as ScheduledTaskMetadata
  if (!scriptContent.value.trim()) {
    ElMessage.warning('Groovy 脚本不能为空')
    return
  }
  const form: ScheduledTaskForm = {
    title: metadata.title,
    cronExpression: metadata.cronExpression,
    timeZone: metadata.timeZone,
    enabled: metadata.enabled,
    paramsJson: metadata.paramsJson,
    scriptContent: scriptContent.value,
  }
  saving.value = true
  try {
    if (editingId.value === null) {
      await createScheduledTask(form)
      ElMessage.success('定时任务已创建')
    } else {
      await updateScheduledTask(editingId.value, form)
      ElMessage.success('定时任务已更新')
    }
    dialogVisible.value = false
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  } finally {
    saving.value = false
  }
}

async function toggleTask(row: ScheduledTask) {
  if (typeof row.id !== 'number') return
  try {
    await toggleScheduledTask(row.id)
    ElMessage.success(row.enabled ? '定时任务已停用' : '定时任务已启用')
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function runTask(row: ScheduledTask) {
  if (typeof row.id !== 'number') return
  try {
    await runScheduledTask(row.id)
    ElMessage.success('手动执行请求已提交')
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeTask(row: ScheduledTask) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除定时任务“${row.title}”吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteScheduledTask(row.id)
    ElMessage.success('定时任务已删除')
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(getApiErrorMessage(error))
  }
}

function openLogs(row: ScheduledTask) {
  if (typeof row.id !== 'number') return
  logsTaskId.value = row.id
  logsTitle.value = `执行日志 - ${row.title}`
  logsVisible.value = true
  logsPageData.pageIndex = 1
  void loadLogs(row.id)
}

async function loadLogs(taskId: number) {
  logsLoading.value = true
  try {
    const res = await queryScheduledTaskLogs(taskId, {
      pageIndex: logsPageData.pageIndex,
      pageSize: logsPageData.pageSize,
    })
    logTableData.value = res.data.items.map((item: ScheduledTaskLog) => ({ ...item }) as Record<string, unknown>)
    logsPageData.total = res.data.total
    logsPageData.pageIndex = res.data.page
    logsPageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '执行日志加载失败'))
  } finally {
    logsLoading.value = false
  }
}

function handleLogPageChange(page: number) {
  logsPageData.pageIndex = page
  if (logsTaskId.value !== null) void loadLogs(logsTaskId.value)
}

function handleLogSizeChange(size: number) {
  logsPageData.pageSize = size
  logsPageData.pageIndex = 1
  if (logsTaskId.value !== null) void loadLogs(logsTaskId.value)
}

function formatTime(value?: string) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

onMounted(() => {
  void queryPage({}, pageData.pageIndex, pageData.pageSize)
})
</script>

<style scoped>
.editor-label {
  margin: 14px 0 8px;
  color: #606266;
  font-size: 14px;
}

.editor-label .required {
  margin-left: 2px;
  color: var(--el-color-danger);
}

.script-hint {
  margin-bottom: 10px;
  color: #8a93a6;
  font-size: 12px;
  line-height: 1.6;
}
</style>
