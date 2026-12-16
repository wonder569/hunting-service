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
        <el-button type="primary" @click="openCreate">新建渠道</el-button>
      </template>
    </AppTable>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px">
      <AppForm ref="refForm" :form-items="formItem" :form-data="initFormData" />
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitData">保存</el-button>
      </template>
    </el-dialog>
    <el-drawer v-model="drawerVisible" title="关联账号" size="50%">
      <AccountList v-if="channelRow" :channel="channelRow" />
    </el-drawer>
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
import {
  createChannel,
  deleteChannel,
  queryChannelPage,
  updateChannel,
  type Channel,
} from '@/services/channels'
import AccountList from './AccountList.vue'

const loginTypeOptions = [
  { label: '扫码', value: '扫码' },
  { label: '短信', value: '短信' },
  { label: '密码', value: '密码' },
]

const queryForm: FormItem[] = [
  { prop: 'channelName', type: 'input', label: '渠道名称' },
  { prop: 'channelUrl', type: 'input', label: '渠道 URL' },
  { prop: 'loginType', label: '登录类型', type: 'select', options: loginTypeOptions },
]

const formItem = computed<FormItem[]>(() => [
  { prop: 'channelName', label: '渠道名称', type: 'input', required: true },
  {
    prop: 'channelUrl',
    type: 'input',
    label: '渠道 URL',
    required: true,
    disabled: editingId.value !== null,
    placeholder: editingId.value === null ? '用于生成 Profile 目录，创建后不可修改' : '渠道 URL 创建后不可修改，需删除后重建',
  },
  { prop: 'weight', label: '权重', type: 'number', required: true, min: 0 },
  { prop: 'loginType', label: '登录类型', type: 'select', options: loginTypeOptions },
  { prop: 'channelDesc', label: '渠道描述', type: 'textarea' },
])

const tableColumn: TableColumn[] = [
  {
    prop: '#',
    label: '操作',
    minWidth: 180,
    fixed: 'left',
    btns: [
      { label: '编辑', type: 'primary', click: (row) => openEdit(row as Channel) },
      { label: '删除', type: 'danger', click: (row) => removeRow(row as Channel) },
      { label: '关联账号', type: 'primary', click: (row) => handleAssociateAccount(row as Channel) },
    ],
  },
  { prop: 'channelName', label: '渠道名称', minWidth: 140 },
  { prop: 'channelUrl', label: '渠道 URL', minWidth: 180 },
  { prop: 'loginType', label: '登录类型', minWidth: 100 },
  { prop: 'weight', label: '权重', minWidth: 90 },
  { prop: 'channelDesc', label: '描述', minWidth: 180 },
]

const defaultForm = (): Channel => ({
  channelName: '',
  channelUrl: '',
  loginType: '扫码',
  weight: 5,
  channelDesc: '',
})

const refForm = ref()
const dialogVisible = ref(false)
const drawerVisible = ref(false)
const channelRow = ref<Channel | null>(null)
const editingId = ref<number | null>(null)

const dialogTitle = computed(() => (editingId.value === null ? '新建渠道' : '编辑渠道'))
const initFormData = ref<Channel>(defaultForm())
const queryParams = reactive<PageQuery>({})
const pageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const tableData = ref<Record<string, unknown>[]>([])
const loading = ref(false)

function handleAssociateAccount(row: Channel) {
  channelRow.value = row
  drawerVisible.value = true
}

async function queryPage(params: PageQuery = {}, pageIndex = 1, pageSize = 10) {
  loading.value = true
  try {
    const res = await queryChannelPage({ ...params, pageIndex, pageSize })
    tableData.value = res.data.items.map((item) => ({ ...item }) as Record<string, unknown>)
    pageData.total = res.data.total
    pageData.pageIndex = res.data.page
    pageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '渠道列表加载失败'))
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

function openEdit(row: Channel) {
  if (typeof row.id !== 'number') return
  editingId.value = row.id
  initFormData.value = {
    ...row,
    weight: Number(row.weight ?? 5),
    loginType: row.loginType || '扫码',
  }
  dialogVisible.value = true
}

async function submitData() {
  const data = await refForm.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  try {
    if (editingId.value === null) {
      await createChannel(data as Omit<Channel, 'id'>)
      ElMessage.success('渠道已创建')
    } else {
      await updateChannel(editingId.value, data as Channel)
      ElMessage.success('渠道已更新')
    }
    dialogVisible.value = false
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeRow(row: Channel) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除渠道 #${row.id} 吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteChannel(row.id)
    ElMessage.success('渠道已删除')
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
