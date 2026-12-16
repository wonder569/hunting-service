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
        <el-button type="primary" @click="openCreate">新建用户</el-button>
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
import { createUser, deleteUser, queryUserPage, updateUser, type User } from '@/services/users'

const queryForm: FormItem[] = [
  { prop: 'username', type: 'input', label: '用户名' },
  { prop: 'email', type: 'input', label: '邮箱' },
]

const refForm = ref()
const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const dialogTitle = computed(() => (editingId.value === null ? '新建用户' : '编辑用户'))
const formItem = computed<FormItem[]>(() => [
  { prop: 'username', label: '用户名', type: 'input', required: true },
  {
    prop: 'password',
    label: '密码',
    type: 'password',
    required: editingId.value === null,
    placeholder: editingId.value === null ? '请输入密码' : '留空表示不修改密码',
  },
  { prop: 'email', label: '邮箱', type: 'input' },
  { prop: 'phone', label: '手机号', type: 'input' },
  {
    prop: 'enabled',
    label: '状态',
    type: 'select',
    required: true,
    options: [
      { label: '启用', value: true },
      { label: '禁用', value: false },
    ],
  },
])

const tableColumn: TableColumn[] = [
  { prop: 'username', label: '用户名', minWidth: 140 },
  { prop: 'email', label: '邮箱', minWidth: 180 },
  { prop: 'phone', label: '手机号', minWidth: 140 },
  { prop: 'enabled', label: '状态', minWidth: 100 },
  {
    prop: '#',
    label: '操作',
    minWidth: 140,
    btns: [
      { label: '编辑', type: 'primary', click: (row) => openEdit(row as User) },
      { label: '删除', type: 'danger', click: (row) => removeRow(row as User) },
    ],
  },
]

const defaultForm = (): User => ({
  username: '',
  password: '',
  email: '',
  phone: '',
  enabled: true,
})

const initFormData = ref<User>(defaultForm())
const queryParams = reactive<PageQuery>({})
const pageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const tableData = ref<Record<string, unknown>[]>([])
const loading = ref(false)

async function queryPage(params: PageQuery = {}, pageIndex = 1, pageSize = 10) {
  loading.value = true
  try {
    const res = await queryUserPage({ ...params, pageIndex, pageSize })
    tableData.value = res.data.items.map((item) => ({ ...item }) as Record<string, unknown>)
    pageData.total = res.data.total
    pageData.pageIndex = res.data.page
    pageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '用户列表加载失败'))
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

function openEdit(row: User) {
  if (typeof row.id !== 'number') return
  editingId.value = row.id
  initFormData.value = { ...row, password: '' }
  dialogVisible.value = true
}

async function submitData() {
  const data = await refForm.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  try {
    if (editingId.value === null) {
      await createUser(data as Omit<User, 'id'>)
      ElMessage.success('用户已创建')
    } else {
      await updateUser(editingId.value, data as User)
      ElMessage.success('用户已更新')
    }
    dialogVisible.value = false
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeRow(row: User) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除用户 #${row.id} 吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteUser(row.id)
    ElMessage.success('用户已删除')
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
