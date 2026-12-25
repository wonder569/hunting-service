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
        <el-button type="primary" @click="openCreate">新建节点</el-button>
      </template>
    </AppTable>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px">
      <AppForm ref="refForm" :form-items="formItem" :form-data="initFormData" />
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitData">保存</el-button>
      </template>
    </el-dialog>
    <el-drawer v-model="accountsVisible" :title="`节点账号 - ${currentNodeName}`" size="60%">
      <div class="relation-tip">
        一个节点可关联多个账号，账号可来自多个渠道；节点同一时刻只运行一个账号的一个任务。
        账号与渠道 URL 共同决定唯一 Profile 目录，节点会自动在用户目录 .hunting 下创建。
      </div>
      <div class="relation-summary">
        账号 {{ nodeAccounts.length }} 个，渠道 {{ nodeChannelNames.length }} 个：
        {{ nodeChannelNames.join('、') || '—' }}
      </div>
      <el-table v-loading="accountsLoading" :data="nodeAccounts" border stripe>
        <el-table-column prop="accountNumber" label="账号" min-width="140" />
        <el-table-column prop="accountUsername" label="持有人" min-width="120" />
        <el-table-column label="渠道" min-width="130">
          <template #default="{ row }">{{ channelLabel(row.relateChannel) }}</template>
        </el-table-column>
      </el-table>
    </el-drawer>
    <el-drawer v-model="toolsVisible"  size="80%"  title="工具管理">
      <ToolsList :node-info="nodeInfo"></ToolsList>
    </el-drawer>
  </AppPage>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import AppForm from '@/components/AppForm.vue'
import AppPage from '@/components/AppPage.vue'
import AppTable from '@/components/AppTable.vue'
import type { FormItem, PageData, TableColumn } from '@/components/types.ts'
import { getApiErrorMessage, type PageQuery } from '@/services/crud.ts'
import { queryAccountPage, type Account } from '@/services/accounts.ts'
import { queryChannelPage, type Channel } from '@/services/channels.ts'
import {
  createEdgeNode,
  deleteEdgeNode,
  queryEdgeNodePage,
  updateEdgeNode,
  type EdgeNode,
} from '@/services/edgeNodes.ts'
import ToolsList from "@/views/EdgeNodesView/ToolsList.vue";

const router = useRouter()
function openInspector(row: EdgeNode) {
  if (typeof row.id !== 'number') return
  const { href } = router.resolve({ name: 'mcp-inspector', params: { nodeId: row.id } })
  window.open(href, '_blank', 'noopener,noreferrer')
}

// 节点Tools 管理
const toolsVisible = ref(false)
const nodeInfo = ref({})
const manageTools = (row : any) => {
  nodeInfo.value = row
  toolsVisible.value = true
}


const queryForm: FormItem[] = [
  { prop: 'nodeName', type: 'input', label: '节点名称' },
  { prop: 'nodeUrl', type: 'input', label: '节点 URL' },
]

const refForm = ref()
const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const dialogTitle = computed(() => (editingId.value === null ? '新建节点' : '编辑节点'))
const formItem = computed<FormItem[]>(() => [
  { prop: 'nodeName', label: '节点名称', type: 'input', required: true },
  {
    prop: 'nodeUrl',
    label: '节点 URL',
    type: 'input',
    required: true,
    placeholder: '节点根地址，例如 http://127.0.0.1:9011（不要带 /mcp）',
  },
  {
    prop: 'apiKey',
    label: 'MCP API Key',
    type: 'password',
    required: editingId.value === null,
    placeholder: editingId.value === null ? '请输入 API Key' : '留空表示不修改现有 API Key',
  },
])

const tableColumn: TableColumn[] = [
  {
    prop: '#',
    label: '操作',
    minWidth: 310,
    btns: [
      { label: '查看账号', type: 'primary', click: (row) => openAccounts(row as EdgeNode) },
      { label: '编辑', type: 'primary', click: (row) => openEdit(row as EdgeNode) },
      { label: '删除', type: 'danger', click: (row) => removeRow(row as EdgeNode) },
      { label: '管理Tools', type: 'primary', click: (row) => manageTools(row as EdgeNode) },
      { label: 'MCP Inspector', type: 'primary', click: (row) => openInspector(row as EdgeNode) },
    ],
  },
  { prop: 'nodeName', label: '节点名称', minWidth: 140 },
  { prop: 'nodeUrl', label: '节点 URL', minWidth: 220 },
  { prop: 'lastActiveTime', label: '最近激活', minWidth: 180 },

]

const defaultForm = (): EdgeNode => ({ nodeName: '', nodeUrl: '', apiKey: '' })
const initFormData = ref<EdgeNode>(defaultForm())
const queryParams = reactive<PageQuery>({})
const pageData = reactive<PageData>({ total: 0, pageIndex: 1, pageSize: 10 })
const tableData = ref<Record<string, unknown>[]>([])
const loading = ref(false)
const accountsVisible = ref(false)
const accountsLoading = ref(false)
const currentNodeName = ref('')
const nodeAccounts = ref<Account[]>([])
const allChannels = ref<Channel[]>([])
const nodeChannelNames = computed(() => {
  const channelIds = new Set(nodeAccounts.value.map((account) => account.relateChannel))
  return allChannels.value
    .filter((channel) => channel.id !== undefined && channelIds.has(channel.id))
    .map((channel) => channel.channelName)
})

async function queryPage(params: PageQuery = {}, pageIndex = 1, pageSize = 10) {
  loading.value = true
  try {
    const res = await queryEdgeNodePage({ ...params, pageIndex, pageSize })
    tableData.value = res.data.items.map((item) => ({ ...item }) as Record<string, unknown>)
    pageData.total = res.data.total
    pageData.pageIndex = res.data.page
    pageData.pageSize = res.data.pageSize
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '节点列表加载失败'))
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

async function openAccounts(row: EdgeNode) {
  if (typeof row.id !== 'number') return
  currentNodeName.value = row.nodeName
  accountsVisible.value = true
  accountsLoading.value = true
  nodeAccounts.value = []
  allChannels.value = []
  try {
    const [accountsRes, channelsRes] = await Promise.all([
      queryAccountPage({ relateEdgeNode: row.id, pageSize: 200 }),
      queryChannelPage({ pageSize: 200 }),
    ])
    nodeAccounts.value = accountsRes.data.items
    allChannels.value = channelsRes.data.items
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '节点账号加载失败'))
  } finally {
    accountsLoading.value = false
  }
}

function channelLabel(value: unknown) {
  return allChannels.value.find((channel) => channel.id === value)?.channelName
    ?? `渠道 ${String(value ?? '—')}`
}

function openEdit(row: EdgeNode) {
  if (typeof row.id !== 'number') return
  editingId.value = row.id
  initFormData.value = { ...row, apiKey: '' }
  dialogVisible.value = true
}

async function submitData() {
  const data = await refForm.value.submitForm().catch(() => undefined)
  if (!data || typeof data !== 'object') return
  try {
    if (editingId.value === null) {
      await createEdgeNode(data as Omit<EdgeNode, 'id'>)
      ElMessage.success('节点已创建')
    } else {
      await updateEdgeNode(editingId.value, data as EdgeNode)
      ElMessage.success('节点已更新')
    }
    dialogVisible.value = false
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error))
  }
}

async function removeRow(row: EdgeNode) {
  if (typeof row.id !== 'number') return
  try {
    await ElMessageBox.confirm(`确定删除节点 #${row.id} 吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
    await deleteEdgeNode(row.id)
    ElMessage.success('节点已删除')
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

<style scoped>
.relation-tip {
  margin-bottom: 12px;
  color: #6b7488;
  font-size: 12px;
  line-height: 1.7;
}

.relation-summary {
  margin-bottom: 12px;
  color: #394357;
  font-size: 13px;
}
</style>
