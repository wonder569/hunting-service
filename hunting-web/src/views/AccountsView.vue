<template>
  <AppPage>
    <AppForm
      :form-items="queryForm"
      :form-data="queryParams"
      inline
    >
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
        <el-button type="primary" @click="openCreate">新建账号</el-button>
      </template>
      <template #relateChannel="{ row }">{{ channelLabel(row.relateChannel) }}</template>
      <template #relateEdgeNode="{ row }">{{ nodeLabel(row.relateEdgeNode) }}</template>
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
import type { FormItem, FormOption, PageData, TableColumn } from '@/components/types'
import { getApiErrorMessage, type PageQuery } from '@/services/crud'
import { createAccount, deleteAccount, queryAccountPage, updateAccount, type Account } from '@/services/accounts'
import { queryChannelPage, type Channel } from '@/services/channels'
import { queryEdgeNodePage, type EdgeNode } from '@/services/edgeNodes'

const channelOptions = ref<FormOption[]>([])
const nodeOptions = ref<FormOption[]>([])

const queryForm = computed<FormItem[]>(() => [
  { prop: 'accountNumber', type: 'input', label: '账号' },
  { prop: 'accountUsername', type: 'input', label: '账号持有人' },
  { prop: 'relateChannel', type: 'select', label: '渠道', options: channelOptions.value },
  { prop: 'relateEdgeNode', type: 'select', label: '节点', options: nodeOptions.value },
])

const refForm = ref()
const editingId = ref<number | null>(null)
const formItem = computed<FormItem[]>(() => [
  {
    prop: 'accountNumber',
    label: '账号',
    type: 'input',
    required: true,
    disabled: editingId.value !== null,
    placeholder: editingId.value === null ? '创建后不可修改' : '账号创建后不可修改，需删除后重建',
  },
  { prop: 'accountPassword', label: '账号密码', type: 'password', placeholder: '留空表示不修改现有密码' },
  { prop: 'accountUsername', label: '账号持有人', type: 'input' },
  { prop: 'accountDesc', label: '账号描述', type: 'textarea' },
  { prop: 'relateChannel', label: '关联渠道', type: 'select', options: channelOptions.value, required: true },
  { prop: 'relateEdgeNode', label: '关联节点', type: 'select', options: nodeOptions.value, required: true },
])

const tableColumn: TableColumn[] = [
  {
    prop: '#',
    label: '操作',
    minWidth: 140,
    btns: [
      { label: '编辑', type: 'primary', click: (row) => openEdit(row as Account) },
      { label: '删除', type: 'danger', click: (row) => removeRow(row as Account) },
    ],
  },
  { prop: 'accountNumber', label: '账号', minWidth: 140 },
  { prop: 'accountUsername', label: '持有人', minWidth: 120 },
  { prop: 'relateChannel', label: '渠道', minWidth: 120 },
  { prop: 'relateEdgeNode', label: '执行节点', minWidth: 120 },

]

const defaultForm = (): Account => ({
  accountNumber: '',
  accountPassword: '',
  accountUsername: '',
  accountDesc: '',
  relateChannel: undefined,
  relateEdgeNode: undefined,
})

const dialogVisible = ref(false)
const dialogTitle = computed(() => (editingId.value === null ? '新建账号' : '编辑账号'))
const initFormData = ref<Account>(defaultForm())
const queryParams = reactive<PageQuery>({})
const pageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const tableData = ref<Record<string, unknown>[]>([])
const loading = ref(false)

function channelLabel(value: unknown) {
  return channelOptions.value.find((option) => option.value === value)?.label ?? '—'
}

function nodeLabel(value: unknown) {
  return nodeOptions.value.find((option) => option.value === value)?.label ?? '—'
}

async function loadOptions() {
  try {
    const [channels, nodes] = await Promise.all([
      queryChannelPage({ pageSize: 100 }),
      queryEdgeNodePage({ pageSize: 100 }),
    ])
    channelOptions.value = channels.data.items.map((item: Channel) => ({
      label: item.channelName || `渠道 ${item.id}`,
      value: Number(item.id),
    }))
    nodeOptions.value = nodes.data.items.map((item: EdgeNode) => ({
      label: item.nodeName || `节点 ${item.id}`,
      value: Number(item.id),
    }))
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '关联选项加载失败'))
  }
}

async function queryPage(params: PageQuery = {}, pageIndex = 1, pageSize = 10) {
  loading.value = true
  try {
    const res = await queryAccountPage({ ...params, pageIndex, pageSize })
    tableData.value = res.data.items.map((item) => ({ ...item }) as Record<string, unknown>)
    pageData.total = res.data.total
    pageData.pageIndex = res.data.page
    pageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '账号列表加载失败'))
  } finally {
    loading.value = false
  }
}

async function handleQuerySubmit(scope:any) {
  const data = await scope.submitForm()
  Object.keys(queryParams).forEach((key) => delete queryParams[key])
  Object.assign(queryParams, data)
  void queryPage(queryParams, 1, pageData.pageSize)
}

function handleQueryReset(scope:any) {
  scope.resetForm();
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

function openEdit(row: Account) {
  if (typeof row.id !== 'number') return
  editingId.value = row.id
  initFormData.value = {
    ...row,
    accountPassword: '',
    relateChannel: row.relateChannel === undefined ? undefined : Number(row.relateChannel),
    relateEdgeNode: row.relateEdgeNode === undefined ? undefined : Number(row.relateEdgeNode),
  }
  dialogVisible.value = true
}

async function submitData() {
  const data = await refForm.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  try {
    if (editingId.value === null) {
      await createAccount(data as Omit<Account, 'id'>)
      ElMessage.success('账号已创建')
    } else {
      await updateAccount(editingId.value, data as Account)
      ElMessage.success('账号已更新')
    }
    dialogVisible.value = false
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeRow(row: Account) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除账号 #${row.id} 吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteAccount(row.id)
    ElMessage.success('账号已删除')
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(getApiErrorMessage(error))
  }
}

onMounted(() => {
  void loadOptions()
  void queryPage({}, pageData.pageIndex, pageData.pageSize)
})
</script>
