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
        <el-button type="primary" @click="openCreate">新建任务</el-button>
      </template>
    </AppTable>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px">
      <AppForm ref="refForm" :form-items="formItem" :form-data="initFormData" />
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitData">保存</el-button>
      </template>
    </el-dialog>
  </AppPage>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppForm from '@/components/AppForm.vue'
import AppPage from '@/components/AppPage.vue'
import AppTable from '@/components/AppTable.vue'
import type { FormItem, PageData, TableColumn } from '@/components/types'
import { getApiErrorMessage, type PageQuery } from '@/services/crud'
import { createTask, deleteTask, queryTaskPage, updateTask, type Task } from '@/services/tasks'

const queryForm: FormItem[] = [
  { prop: 'traceId', type: 'input', label: 'Trace ID' },
  { prop: 'taskId', type: 'input', label: '任务 ID' },
]

const formItem: FormItem[] = [
  { prop: 'traceId', label: 'Trace ID', type: 'input' },
  { prop: 'taskId', label: '任务 ID', type: 'input', required: true },
  { prop: 'paramsPayload', label: '任务参数', type: 'textarea', rows: 5 },
  { prop: 'resultPayload', label: '执行结果', type: 'textarea', rows: 5 },
]

const tableColumn: TableColumn[] = [
  { prop: 'traceId', label: 'Trace ID', minWidth: 160 },
  { prop: 'taskId', label: '任务 ID', minWidth: 140 },
  { prop: 'taskType', label: '任务类型', minWidth: 120 },
  { prop: 'taskStatus', label: '任务状态', minWidth: 120 },
  { prop: 'targetCount', label: '目标数', minWidth: 80 },
  { prop: 'foundCount', label: '已找到', minWidth: 80 },
  { prop: 'uploadedCount', label: '已上传', minWidth: 80 },
  { prop: 'paramsPayload', label: '任务参数', minWidth: 220 },
  { prop: 'resultPayload', label: '执行结果', minWidth: 220 },
  {
    prop: '#',
    label: '操作',
    minWidth: 140,
    btns: [
      { label: '编辑', type: 'primary', click: (row) => openEdit(row as Task) },
      { label: '删除', type: 'danger', click: (row) => removeRow(row as Task) },
    ],
  },
]

const defaultForm = (): Task => ({
  traceId: '',
  taskId: '',
  paramsPayload: '',
  resultPayload: '',
})

const refForm = ref()
const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const dialogTitle = computed(() => (editingId.value === null ? '新建任务' : '编辑任务'))
const initFormData = ref<Task>(defaultForm())
const queryParams = reactive<PageQuery>({})
const pageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const tableData = ref<Record<string, unknown>[]>([])
const loading = ref(false)

async function queryPage(params: PageQuery = {}, pageIndex = 1, pageSize = 10) {
  loading.value = true
  try {
    const res = await queryTaskPage({ ...params, pageIndex, pageSize })
    tableData.value = res.data.items.map((item) => ({ ...item }) as Record<string, unknown>)
    pageData.total = res.data.total
    pageData.pageIndex = res.data.page
    pageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '任务列表加载失败'))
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
  dialogVisible.value = true
}

function openEdit(row: Task) {
  if (typeof row.id !== 'number') return
  editingId.value = row.id
  initFormData.value = { ...row }
  dialogVisible.value = true
}

async function submitData() {
  const data = await refForm.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  try {
    if (editingId.value === null) {
      await createTask(data as Omit<Task, 'id'>)
      ElMessage.success('任务已创建')
    } else {
      await updateTask(editingId.value, data as Task)
      ElMessage.success('任务已更新')
    }
    dialogVisible.value = false
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeRow(row: Task) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除任务 #${row.id} 吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteTask(row.id)
    ElMessage.success('任务已删除')
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(getApiErrorMessage(error))
  }
}

onMounted(() => {
  void queryPage({}, pageData.pageIndex, pageData.pageSize)
})
</script>
