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
      <template #taskActions="{ row }">
        <el-button link type="primary" @click="openAttempts(row as Task)">执行段</el-button>
        <el-button v-if="canReconcile(row as Task)" link type="primary" @click="openHuntingReview(row as Task)">MQ 对账</el-button>
        <el-button link type="primary" @click="openEdit(row as Task)">编辑</el-button>
        <el-button link type="danger" @click="removeRow(row as Task)">删除</el-button>
      </template>
    </AppTable>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px">
      <el-alert
        v-if="editingId === null"
        class="create-note"
        type="info"
        :closable="false"
        title="保存仅创建主任务，不会入队。创建后可在「执行段」中单独入队。"
      />
      <AppForm ref="refForm" :form-items="formItem" :form-data="initFormData" />
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitData">保存</el-button>
      </template>
    </el-dialog>
    <el-drawer v-model="attemptsVisible" title="任务执行段" size="min(960px, 100%)">
      <div class="attempt-toolbar">
        <span class="attempt-task-id">任务 ID：{{ attemptTaskId }}</span>
        <el-button :loading="attemptsLoading" @click="refreshAttempts">刷新</el-button>
        <el-button type="primary" @click="openEnqueue">新增执行段入队</el-button>
      </div>
      <el-alert
        v-if="attemptsError"
        class="attempt-notice"
        type="error"
        :closable="false"
        :title="attemptsError"
        show-icon
      />
      <el-alert
        v-if="attempts.some((row) => row.status === 'NEEDS_REVIEW' || row.errorCode === 'OUTCOME_UNKNOWN')"
        class="attempt-notice"
        type="warning"
        :closable="false"
        title="存在待核实的执行段：节点可能已经执行，请先核实结果，不要据此重复入队。"
        show-icon
      />
      <el-table
        v-loading="attemptsLoading"
        :data="attempts"
        :empty-text="attemptsLoading ? '正在加载…' : attemptsError ? '无法加载执行段' : '此任务暂无执行段'"
        row-key="id"
        border
        stripe
      >
        <el-table-column prop="id" label="执行段 ID" width="96" />
        <el-table-column prop="toolName" label="节点工具" min-width="135" show-overflow-tooltip />
        <el-table-column label="渠道 ID" width="85">
          <template #default="{ row }">{{ row.channelId ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="节点" min-width="115">
          <template #default="{ row }">
            <div>{{ row.nodeId == null ? '未绑定' : `ID：${row.nodeId}` }}</div>
            <div v-if="row.jobId" class="attempt-detail">
              {{ row.jobId === '<submitting>' ? '节点提交未确认' : `作业：${row.jobId}` }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="92">
          <template #default="{ row }">
            <el-tag :type="attemptStatus(row.status).type" effect="light">
              {{ attemptStatus(row.status).label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="原因 / 待核实" min-width="235">
          <template #default="{ row }">
            <el-tag v-if="row.status !== 'NEEDS_REVIEW' && row.errorCode === 'OUTCOME_UNKNOWN'" type="warning" effect="light">
              待核实
            </el-tag>
            <div v-if="row.errorCode" class="attempt-detail">{{ row.errorCode }}</div>
            <div v-if="row.reason" class="attempt-reason">{{ row.reason }}</div>
            <span v-if="!row.errorCode && !row.reason">—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="104">
          <template #default="{ row }">
            <el-button v-if="row.status === 'NEEDS_REVIEW'" link type="primary" @click="openReview(row)">
              核实结案
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>
    <el-dialog
      v-model="enqueueVisible"
      title="新增执行段入队"
      width="min(560px, calc(100% - 32px))"
      :show-close="!enqueuing"
      :close-on-click-modal="false"
      :close-on-press-escape="!enqueuing"
    >
      <p class="enqueue-note">
        任务 ID：{{ attemptTaskId }}。确认后将新增一个执行段，由调度器选择节点执行指定工具。
      </p>
      <el-form :model="enqueueForm" label-width="auto" :disabled="enqueuing" @submit.prevent="submitEnqueue">
        <el-form-item label="渠道 ID" required>
          <el-input v-model="enqueueForm.channelId" inputmode="numeric" placeholder="填写已有渠道的数字 ID" />
        </el-form-item>
        <el-form-item label="工具名称" required>
          <el-input v-model="enqueueForm.toolName" :maxlength="255" placeholder="填写节点工具的注册名称" />
        </el-form-item>
        <el-form-item label="工具参数">
          <el-input v-model="enqueueForm.argumentsText" type="textarea" :rows="4" placeholder="JSON 对象，留空表示 {}" />
        </el-form-item>
        <el-form-item label="作业键">
          <el-input v-model="enqueueForm.jobKey" :maxlength="128" placeholder="留空由服务端生成" />
        </el-form-item>
        <el-form-item label="优先级">
          <el-input v-model="enqueueForm.priority" inputmode="numeric" placeholder="整数，留空按 0 处理" />
        </el-form-item>
      </el-form>
      <el-alert v-if="enqueueError" :title="enqueueError" type="error" :closable="false" show-icon />
      <template #footer>
        <el-button :disabled="enqueuing" @click="enqueueVisible = false">取消</el-button>
        <el-button type="primary" :loading="enqueuing" @click="submitEnqueue">确认入队</el-button>
      </template>
    </el-dialog>
    <el-dialog
      v-model="reviewVisible"
      title="人工核实结案"
      width="min(560px, calc(100% - 32px))"
      :show-close="!reviewSubmitting"
      :close-on-click-modal="false"
      :close-on-press-escape="!reviewSubmitting"
    >
      <p class="enqueue-note">执行段 #{{ reviewAttempt?.id }} · 节点 ID：{{ reviewAttempt?.nodeId ?? '未绑定' }} · 渠道 ID：{{ reviewAttempt?.channelId ?? '—' }}</p>
      <el-alert class="attempt-notice" type="warning" :closable="false" show-icon title="结案前请先核实">
        必须先在节点/渠道确认操作已经停止，并核实是否产生了副作用。结案只记录核实结果，不会重跑执行段，也不会停止仍在进行的操作。
      </el-alert>
      <el-form :model="reviewForm" label-position="top" :disabled="reviewSubmitting" @submit.prevent="submitReview">
        <el-form-item label="结案状态" required>
          <el-radio-group v-model="reviewForm.status">
            <el-radio value="FAILED">失败</el-radio>
            <el-radio value="CANCELLED">已取消</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="核实依据（1 至 1000 字）" required>
          <el-input
            v-model="reviewForm.reason"
            type="textarea"
            :rows="4"
            :maxlength="1000"
            show-word-limit
            placeholder="说明如何确认操作已停止，以及核实到的副作用。"
          />
        </el-form-item>
        <el-checkbox v-model="reviewForm.confirmed" class="review-confirmation">
          我已确认操作停止，并核实了可能的副作用。
        </el-checkbox>
      </el-form>
      <el-alert v-if="reviewError" :title="reviewError" type="error" :closable="false" show-icon />
      <template #footer>
        <el-button :disabled="reviewSubmitting" @click="reviewVisible = false">关闭</el-button>
        <el-button type="primary" :loading="reviewSubmitting" @click="submitReview">确认结案</el-button>
      </template>
    </el-dialog>
    <el-drawer
      v-model="huntingVisible"
      title="MQ 任务对账"
      size="min(960px, 100%)"
      :show-close="!huntingSubmitting"
      :close-on-click-modal="!huntingSubmitting"
      :close-on-press-escape="!huntingSubmitting"
    >
      <div class="attempt-toolbar">
        <span class="attempt-task-id">任务 ID：{{ huntingTask?.taskId }}</span>
        <el-button :loading="huntingLoading" :disabled="huntingSubmitting" @click="refreshHunting()">刷新</el-button>
      </div>
      <el-alert v-if="huntingTaskError" class="attempt-notice" type="error" :closable="false" :title="huntingTaskError" show-icon />
      <section v-if="huntingTask" class="attempt-notice" aria-labelledby="hunting-callback-heading">
        <h3 id="hunting-callback-heading">平台状态回调</h3>
        <el-descriptions :column="1" border>
          <el-descriptions-item label="最近成功状态">{{ huntingTask.callbackStatus || '—' }}</el-descriptions-item>
          <el-descriptions-item label="阻塞目标状态">{{ huntingTask.callbackBlockedStatus || '—' }}</el-descriptions-item>
          <el-descriptions-item label="最近回调错误">
            <span class="attempt-reason">{{ huntingTask.callbackError || '—' }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <el-button
          v-if="huntingTask.callbackBlockedStatus"
          class="hunting-control"
          :loading="callbackRetrying"
          :disabled="huntingTaskLoading || !!huntingTaskError || huntingSubmitting"
          @click="retryCallback"
        >重试状态回调</el-button>
      </section>
      <section aria-labelledby="hunting-uploads-heading">
        <h3 id="hunting-uploads-heading">结果未知的上传</h3>
        <el-alert class="attempt-notice" type="warning" :closable="false" show-icon title="结果未知，不会自动重传">
          请先在平台核实候选人及文件是否已送达。只有明确确认未送达并选择允许重试，才会重新进入上传队列。
        </el-alert>
        <el-alert v-if="huntingUploadsError" class="attempt-notice" type="error" :closable="false" :title="huntingUploadsError" show-icon />
        <el-table
          v-loading="huntingUploadsLoading"
          :data="huntingUploads"
          :empty-text="huntingUploadsLoading ? '正在加载…' : huntingUploadsError ? '无法加载上传记录' : '本页没有结果未知的上传'"
          row-key="id"
          border
          stripe
        >
          <el-table-column prop="id" label="记录 ID" width="90" />
          <el-table-column prop="candidateId" label="候选人 ID" width="100" />
          <el-table-column label="平台核实线索" min-width="180">
            <template #default="{ row }">
              <div class="attempt-detail">外部 ID：{{ row.externalId || '—' }}</div>
              <div class="attempt-detail">文件：{{ row.fileName || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="attempts" label="尝试次数" width="90" />
          <el-table-column label="最近上传错误" min-width="180">
            <template #default="{ row }"><span class="attempt-reason">{{ row.lastError || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="操作" width="104">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="huntingLoading || huntingSubmitting" @click="openUploadReview(row)">
                核实对账
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="attempt-toolbar hunting-control">
          <span class="attempt-task-id">第 {{ huntingPage + 1 }} 页 · 每页 {{ huntingPageSize }} 条</span>
          <el-button :disabled="huntingPage === 0 || huntingUploadsLoading || huntingSubmitting" @click="loadHuntingUploads(huntingPage - 1)">上一页</el-button>
          <el-button :disabled="huntingUploads.length < huntingPageSize || huntingUploadsLoading || huntingSubmitting" @click="loadHuntingUploads(huntingPage + 1)">下一页</el-button>
        </div>
      </section>
    </el-drawer>
    <el-dialog
      v-model="uploadReviewVisible"
      title="人工核实上传结果"
      width="min(560px, calc(100% - 32px))"
      :show-close="!uploadReviewSubmitting"
      :close-on-click-modal="false"
      :close-on-press-escape="!uploadReviewSubmitting"
    >
      <p class="enqueue-note">上传记录 #{{ reviewUpload?.id }} · 候选人 ID：{{ reviewUpload?.candidateId }} · 已尝试 {{ reviewUpload?.attempts }} 次</p>
      <p class="enqueue-note">如果在平台上仍无法确认是否送达，请关闭窗口，保持未知状态。</p>
      <el-form :model="uploadReviewForm" label-position="top" :disabled="uploadReviewSubmitting || !!uploadReviewError" @submit.prevent="submitUploadReview">
        <el-form-item label="平台核实结果" required>
          <el-radio-group v-model="uploadReviewForm.action" class="hunting-options">
            <el-radio value="CONFIRM_SENT">已上传：登记平台资产，不重传</el-radio>
            <el-radio value="CONFIRM_NOT_SENT_RELEASE">未上传：释放候选人，不重试此记录</el-radio>
            <el-radio value="CONFIRM_NOT_SENT_RETRY">未上传：允许调度器重试上传</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="uploadReviewForm.action === 'CONFIRM_SENT'" label="平台资产 ID" required>
          <el-input v-model="uploadReviewForm.assetId" :maxlength="128" placeholder="填写在平台核实到的资产 ID" />
        </el-form-item>
        <el-checkbox v-model="uploadReviewForm.confirmed" class="review-confirmation">
          我已在平台核实实际上传结果，并确认执行所选操作。
        </el-checkbox>
      </el-form>
      <el-alert v-if="uploadReviewError" type="error" :closable="false" :title="uploadReviewError" show-icon />
      <template #footer>
        <el-button :disabled="uploadReviewSubmitting" @click="uploadReviewVisible = false">关闭</el-button>
        <el-button type="primary" :loading="uploadReviewSubmitting" :disabled="!canSubmitUploadReview" @click="submitUploadReview">提交对账</el-button>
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
import {
  createTask, deleteTask, enqueueTaskAttempt, getTask, queryTaskAttempts, queryTaskPage, queryUnknownHuntingUploads,
  reconcileHuntingUpload, resolveTaskAttemptReview, retryHuntingCallback, updateTask,
  type HuntingUpload, type HuntingUploadReconciliation, type Task, type TaskAttempt, type TaskAttemptRequest,
  type TaskAttemptReviewResolution,
} from '@/services/tasks'
import { ApiError } from '@/utils/request'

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
    prop: 'taskActions',
    label: '操作',
    minWidth: 242,
    fixed: 'right',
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

const attemptsVisible = ref(false)
const attemptTaskId = ref('')
const attempts = ref<TaskAttempt[]>([])
const attemptsLoading = ref(false)
const attemptsError = ref('')
let attemptQueryVersion = 0

const enqueueVisible = ref(false)
const enqueuing = ref(false)
const enqueueError = ref('')
const emptyEnqueueForm = () => ({ channelId: '', toolName: '', argumentsText: '', jobKey: '', priority: '' })
const enqueueForm = reactive(emptyEnqueueForm())

const reviewVisible = ref(false)
const reviewAttempt = ref<TaskAttempt | null>(null)
const reviewSubmitting = ref(false)
const reviewError = ref('')
const emptyReviewForm = () => ({ status: '' as TaskAttemptReviewResolution['status'] | '', reason: '', confirmed: false })
const reviewForm = reactive(emptyReviewForm())

const huntingVisible = ref(false)
const huntingTask = ref<Task | null>(null)
const huntingTaskLoading = ref(false)
const huntingTaskError = ref('')
const callbackRetrying = ref(false)
const huntingUploads = ref<HuntingUpload[]>([])
const huntingUploadsLoading = ref(false)
const huntingUploadsError = ref('')
const huntingPageSize = 50
const huntingPage = ref(0)
let huntingTaskVersion = 0
let huntingUploadsVersion = 0

const uploadReviewVisible = ref(false)
const reviewUpload = ref<HuntingUpload | null>(null)
const uploadReviewSubmitting = ref(false)
const uploadReviewError = ref('')
const emptyUploadReviewForm = () => ({
  action: '' as HuntingUploadReconciliation['action'] | '', assetId: '', confirmed: false,
})
const uploadReviewForm = reactive(emptyUploadReviewForm())
const huntingLoading = computed(() => huntingTaskLoading.value || huntingUploadsLoading.value)
const huntingSubmitting = computed(() => callbackRetrying.value || uploadReviewSubmitting.value)
const canSubmitUploadReview = computed(() => {
  const { action, assetId, confirmed } = uploadReviewForm
  return !!reviewUpload.value && !!action && confirmed && !uploadReviewError.value
    && (action !== 'CONFIRM_SENT' || (assetId.trim().length > 0 && assetId.trim().length <= 128))
})

function canReconcile(row: Task) {
  return typeof row.id === 'number' && row.taskType === 'COLLECT' && row.mqRequestKey != null
    && (row.targetCount ?? 0) > 0
}

function openHuntingReview(row: Task) {
  if (!canReconcile(row) || huntingSubmitting.value) return
  huntingTask.value = row
  huntingPage.value = 0
  huntingUploads.value = []
  huntingVisible.value = true
  void refreshHunting()
}

async function loadHuntingTask() {
  const id = huntingTask.value?.id
  if (id === undefined) return
  const version = ++huntingTaskVersion
  huntingTaskLoading.value = true
  huntingTaskError.value = ''
  try {
    const { data } = await getTask(id)
    if (version === huntingTaskVersion) huntingTask.value = data
  } catch (error) {
    if (version === huntingTaskVersion) {
      huntingTaskError.value = `无法刷新回调状态：${getApiErrorMessage(error)}（仍显示上次结果）`
    }
  } finally {
    if (version === huntingTaskVersion) huntingTaskLoading.value = false
  }
}

async function loadHuntingUploads(page: number, backtrack = false) {
  const id = huntingTask.value?.id
  if (id === undefined || page < 0) return
  const version = ++huntingUploadsVersion
  huntingUploadsLoading.value = true
  huntingUploadsError.value = ''
  huntingUploads.value = []
  try {
    let { data } = await queryUnknownHuntingUploads(id, page)
    while (backtrack && data.length === 0 && page > 0 && version === huntingUploadsVersion && huntingVisible.value) {
      ({ data } = await queryUnknownHuntingUploads(id, --page))
    }
    if (version === huntingUploadsVersion) {
      huntingUploads.value = data
      huntingPage.value = page
    }
  } catch (error) {
    if (version === huntingUploadsVersion) huntingUploadsError.value = `上传记录加载失败：${getApiErrorMessage(error)}`
  } finally {
    if (version === huntingUploadsVersion) huntingUploadsLoading.value = false
  }
}

async function refreshHunting() {
  await Promise.all([loadHuntingTask(), loadHuntingUploads(huntingPage.value, true)])
}

async function retryCallback() {
  const task = huntingTask.value
  if (task?.id === undefined || !task.callbackBlockedStatus || huntingTaskLoading.value || huntingTaskError.value || huntingSubmitting.value) return
  callbackRetrying.value = true
  try {
    await ElMessageBox.confirm('确认重试向平台发送任务状态？此操作不是重传简历。', '重试状态回调', {
      type: 'warning', confirmButtonText: '重试回调', cancelButtonText: '取消',
    })
    const { data } = await retryHuntingCallback(task.id)
    huntingTask.value = data
    if (data.callbackError || data.callbackBlockedStatus) {
      ElMessage.warning('回调仍未成功，请查看最新回调状态和错误。')
    } else {
      ElMessage.success('状态回调重试成功')
    }
    await queryPage(queryParams, pageData.pageIndex, pageData.pageSize)
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(`${getApiErrorMessage(error, '回调重试请求失败')}。请查看刷新后的状态再决定是否重试。`)
    await loadHuntingTask()
  } finally {
    callbackRetrying.value = false
  }
}

function openUploadReview(row: HuntingUpload) {
  if (row.status !== 'UNKNOWN' || huntingLoading.value || huntingSubmitting.value) return
  reviewUpload.value = row
  Object.assign(uploadReviewForm, emptyUploadReviewForm())
  uploadReviewError.value = ''
  uploadReviewVisible.value = true
}

async function submitUploadReview() {
  const id = huntingTask.value?.id
  const upload = reviewUpload.value
  const { action, assetId } = uploadReviewForm
  if (id === undefined || !upload || !action || !canSubmitUploadReview.value || huntingSubmitting.value) return
  const expectedAttempts = upload.attempts
  const data: HuntingUploadReconciliation = action === 'CONFIRM_SENT'
    ? { action, expectedAttempts, assetId: assetId.trim() }
    : { action, expectedAttempts }
  uploadReviewSubmitting.value = true
  try {
    await reconcileHuntingUpload(id, upload.id, data)
    ElMessage.success(action === 'CONFIRM_NOT_SENT_RETRY' ? '已允许调度器重试上传，尚未确认送达' : '已记录人工对账结果')
    uploadReviewVisible.value = false
    await Promise.all([refreshHunting(), queryPage(queryParams, pageData.pageIndex, pageData.pageSize)])
  } catch (error) {
    uploadReviewError.value = `${getApiErrorMessage(error, '对账请求失败')}。请关闭窗口，查看刷新后的记录，并重新核实后再处理。`
    await refreshHunting()
  } finally {
    uploadReviewSubmitting.value = false
  }
}

function attemptStatus(status: string): { label: string; type: 'info' | 'primary' | 'success' | 'danger' | 'warning' } {
  switch (status) {
    case 'QUEUED': return { label: '排队中', type: 'info' }
    case 'SUBMITTED': return { label: '已提交', type: 'primary' }
    case 'RUNNING': return { label: '执行中', type: 'primary' }
    case 'SUCCEEDED': return { label: '成功', type: 'success' }
    case 'FAILED': return { label: '失败', type: 'danger' }
    case 'CANCELLED': return { label: '已取消', type: 'info' }
    case 'NEEDS_REVIEW': return { label: '待核实', type: 'warning' }
    default: return { label: status || '—', type: 'info' }
  }
}

function openAttempts(row: Task) {
  attemptTaskId.value = row.taskId
  attempts.value = []
  attemptsVisible.value = true
  void refreshAttempts()
}

async function refreshAttempts() {
  const version = ++attemptQueryVersion
  const taskId = attemptTaskId.value
  attemptsLoading.value = true
  attemptsError.value = ''
  try {
    const { data } = await queryTaskAttempts(taskId)
    if (version === attemptQueryVersion) attempts.value = data
  } catch (error) {
    if (version === attemptQueryVersion) {
      attemptsError.value = `执行段刷新失败：${getApiErrorMessage(error)}${attempts.value.length ? '（仍显示上次查询结果）' : ''}`
    }
  } finally {
    if (version === attemptQueryVersion) attemptsLoading.value = false
  }
}

function openEnqueue() {
  Object.assign(enqueueForm, emptyEnqueueForm())
  enqueueError.value = ''
  enqueueVisible.value = true
}

function parseInt32(input: string) {
  const value = /^-?\d+$/.test(input) ? Number(input) : NaN
  return Number.isInteger(value) && value >= -2147483648 && value <= 2147483647 ? value : undefined
}

function buildEnqueueRequest(): TaskAttemptRequest {
  const channelId = parseInt32(enqueueForm.channelId.trim())
  if (channelId === undefined) throw new Error('请填写有效的渠道 ID（整数）')
  const toolName = enqueueForm.toolName.trim()
  if (!toolName) throw new Error('请填写工具名称')

  const data: TaskAttemptRequest = { taskId: attemptTaskId.value, channelId, toolName }
  const argumentsText = enqueueForm.argumentsText.trim()
  if (argumentsText) {
    let parsed: unknown
    try {
      parsed = JSON.parse(argumentsText)
    } catch {
      throw new Error('工具参数不是有效的 JSON')
    }
    if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('工具参数必须是 JSON 对象')
    }
    data.arguments = parsed as Record<string, unknown>
  }
  const jobKey = enqueueForm.jobKey.trim()
  if (jobKey) data.jobKey = jobKey
  const priorityText = enqueueForm.priority.trim()
  if (priorityText) {
    const priority = parseInt32(priorityText)
    if (priority === undefined) throw new Error('请填写有效的优先级（整数）')
    data.priority = priority
  }
  return data
}

async function submitEnqueue() {
  if (enqueuing.value) return
  enqueueError.value = ''
  let data: TaskAttemptRequest
  try {
    data = buildEnqueueRequest()
  } catch (error) {
    enqueueError.value = getApiErrorMessage(error)
    return
  }

  enqueuing.value = true
  try {
    const response = await enqueueTaskAttempt(data)
    ElMessage.success(`执行段 #${response.data.id} 已入队`)
    enqueueVisible.value = false
    void refreshAttempts()
  } catch (error) {
    enqueueError.value = `${getApiErrorMessage(error, '入队请求失败')}。如无法确认是否成功，请先刷新执行段列表再决定是否重试。`
  } finally {
    enqueuing.value = false
  }
}

function openReview(row: TaskAttempt) {
  if (row.status !== 'NEEDS_REVIEW' || reviewSubmitting.value) return
  reviewAttempt.value = row
  Object.assign(reviewForm, emptyReviewForm())
  reviewError.value = ''
  reviewVisible.value = true
}

async function submitReview() {
  const attempt = reviewAttempt.value
  if (!attempt || reviewSubmitting.value) return
  if (!attempts.value.some((row) => row.id === attempt.id && row.status === 'NEEDS_REVIEW')) {
    reviewError.value = '该执行段已不处于待核实状态，无法结案。'
    return
  }

  const { status, confirmed } = reviewForm
  const reason = reviewForm.reason.trim()
  if (status !== 'FAILED' && status !== 'CANCELLED') {
    reviewError.value = '请选择结案状态。'
    return
  }
  if (reason.length < 1 || reason.length > 1000) {
    reviewError.value = '请填写 1 至 1000 字的核实依据。'
    return
  }
  if (!confirmed) {
    reviewError.value = '请确认操作已停止，并已核实可能产生的副作用。'
    return
  }

  reviewError.value = ''
  reviewSubmitting.value = true
  try {
    await resolveTaskAttemptReview(attempt.id, { status, reason })
    ElMessage.success(`执行段 #${attempt.id} 已结案`)
    reviewVisible.value = false
    await Promise.all([refreshAttempts(), queryPage(queryParams, pageData.pageIndex, pageData.pageSize)])
  } catch (error) {
    reviewError.value = getApiErrorMessage(error, '结案请求失败')
    if (error instanceof ApiError && error.status === 409) await refreshAttempts()
  } finally {
    reviewSubmitting.value = false
  }
}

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
      ElMessage.success('主任务已创建，未入队')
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

<style scoped>
.create-note,
.attempt-notice {
  margin-bottom: 12px;
}

.attempt-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.attempt-toolbar :deep(.el-button + .el-button) {
  margin-left: 0;
}

.attempt-task-id {
  flex: 1 1 220px;
  overflow-wrap: anywhere;
  color: var(--el-text-color-primary);
}

.attempt-detail,
.enqueue-note {
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}

.attempt-reason {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.enqueue-note {
  margin: 0 0 16px;
}

.hunting-control {
  margin-top: 12px;
}

.hunting-options {
  display: grid;
  gap: 8px;
}

.hunting-options :deep(.el-radio) {
  height: auto;
  margin-right: 0;
  white-space: normal;
}

.review-confirmation {
  height: auto;
  margin-bottom: 12px;
  white-space: normal;
}
</style>
