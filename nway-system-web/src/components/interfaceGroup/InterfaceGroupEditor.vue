<template>
  <el-dialog :model-value="visible" :width="fullscreen ? '100%' : '1080px'" :fullscreen="fullscreen"
             :close-on-click-modal="false" draggable align-center @update:model-value="close">
    <template #header>
      <div class="group-editor-header">
        <div class="group-editor-title">
          <span class="dialog-title">{{ form.id ? '编排接口组' : '新建接口组' }}</span>
          <el-tag v-if="form.status" size="small" :type="statusTag(form.status)">{{ statusLabel(form.status) }}</el-tag>
          <span class="dialog-sub">组是面向模型的业务说明书：1 个主目标 + N 个只读支撑步骤</span>
        </div>
        <el-button link :icon="fullscreen ? ScaleToOriginal : FullScreen" @click="fullscreen = !fullscreen">
          {{ fullscreen ? '退出全屏' : '全屏' }}
        </el-button>
      </div>
    </template>

    <div class="dialog-body" :style="{ maxHeight: fullscreen ? 'calc(100vh - 170px)' : '70vh' }">
      <el-divider content-position="left">基本信息</el-divider>
      <el-form label-width="110px" label-position="left">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="组编码" required>
              <el-input v-model="form.groupCode" placeholder="leave_apply" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="组名称" required>
              <el-input v-model="form.name" placeholder="员工请假申请" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="业务描述" required>
              <el-input v-model="form.description" type="textarea" :rows="2"
                        placeholder="面向模型说明：先查询员工与假期余额，再提交请假审批" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="归属应用">
              <el-select v-model="form.appCode" clearable filterable placeholder="默认取主目标接口 appCode"
                         style="width: 100%">
                <el-option v-for="app in appSelectOptions" :key="app.appCode"
                           :label="appOptionLabel(app)" :value="app.appCode" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="归属租户">
              <el-select v-model="form.tenantCode" clearable filterable :placeholder="tenantPlaceholder"
                         style="width: 100%">
                <el-option v-for="tenant in tenantOptions" :key="tenant.tenantCode"
                           :label="tenant.tenantName || tenant.tenantCode" :value="tenant.tenantCode" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="检索关键词">
              <el-input v-model="form.searchKeywords" placeholder="同义词/简称/业务黑话，多个用空格或逗号分隔" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="用户表达示例">
              <el-input v-model="examplesText" type="textarea" :rows="2" placeholder="每行一条，例如：帮我提交请假申请" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>

      <el-divider content-position="left">主目标接口（唯一）</el-divider>
      <div class="target-row">
        <el-select :model-value="targetCode" filterable remote clearable :remote-method="searchTargets"
                   :loading="targetLoading" placeholder="搜索已发布接口，按名称/编码" style="flex: 1"
                   @change="onTargetChange">
          <el-option v-for="item in targetOptions" :key="item.interfaceCode"
                     :label="optionLabel(item)" :value="item.interfaceCode" />
        </el-select>
        <el-button :disabled="!target" @click="syncTargetHints">同步目标入参提示</el-button>
      </div>
      <div v-if="target" class="target-card" :class="{ 'is-write': isWrite(target.riskLevel) }">
        <div class="target-line">
          <span class="target-name">{{ target.name }}</span>
          <span class="target-code">{{ target.interfaceCode }}</span>
          <el-tag size="small" :type="riskTag(target.riskLevel)">{{ riskLabel(target.riskLevel) }}</el-tag>
          <el-tag size="small" :type="target.status === 'PUBLISHED' ? 'success' : 'warning'">
            {{ statusLabel(target.status) }}
          </el-tag>
          <span class="target-app">{{ target.appCode }}</span>
        </div>
        <div class="target-extra">
          <span>风险：{{ riskLabel(target.riskLevel) }}</span>
          <span v-if="isWrite(target.riskLevel)">提交时会单独确认</span>
          <span v-else>只读主目标（只读能力组）</span>
          <span v-if="target.status !== 'PUBLISHED'" class="warn-text">主目标接口未发布，组不可发布</span>
        </div>
        <div v-if="eligibility" class="eligibility" :class="{ 'over-threshold': fieldOverThreshold }">
          <span>完全由用户填写的必填字段：{{ eligibility.userFilledFieldCount }} / {{ eligibility.maxUserFields }}</span>
          <span v-if="fieldOverThreshold">超过提示阈值，建议在对话中引导用户到业务页面办理（仍可建组/发布）</span>
        </div>
        <div class="target-note">
          <span class="hint-title">主目标步骤说明</span>
          <el-input v-model="targetNote" type="textarea" :rows="2"
                    placeholder="例如：提交请假申请并发起审批流程" />
        </div>
        <div class="hint-table">
          <div class="hint-head">
            <span class="hint-title">参数提示（可选，只作为给模型的说明）</span>
            <el-button link type="primary" @click="addHint('target')">添加提示</el-button>
          </div>
          <div v-for="(hint, index) in targetHints" :key="`t-${index}`" class="hint-row">
            <el-input v-model="hint.arg" placeholder="参数名，如 employeeId" />
            <el-input v-model="hint.from" placeholder="来源提示，如 employee 步骤输出 $.employeeId" />
            <el-button link type="danger" @click="targetHints.splice(index, 1)">移除</el-button>
          </div>
          <div v-if="!targetHints.length" class="hint-empty">未配置参数提示</div>
        </div>
        <div class="target-warn">
          组内最多一个写接口；如果业务需要多个写操作，由模型在运行时逐个调用并确认，不能配置第二个写接口。
        </div>
      </div>
      <div v-else class="target-empty">请选择主目标接口</div>

      <el-divider content-position="left">
        支撑步骤（只读，可选）
        <span v-if="supportSteps.length" class="step-count">共 {{ supportSteps.length }} 个</span>
      </el-divider>
      <div class="flow-preview">
        <span class="flow-label">流程预览</span>
        <span class="flow-text">{{ flowPreview }}</span>
        <span class="flow-tip">拖动页签可调整步骤顺序</span>
      </div>
      <div ref="stepTabsWrap" class="step-tabs-wrap"
           @dragstart="onTabDragStart" @dragover="onTabDragOver"
           @drop="onTabDrop" @dragend="onTabDragEnd">
        <el-tabs v-model="activeStepTab" type="card" class="step-tabs" editable
                 @tab-add="openStepDialog" @tab-remove="onStepTabRemove">
          <template #add-icon>
            <el-tooltip content="添加支撑步骤" placement="top">
              <el-icon><Plus /></el-icon>
            </el-tooltip>
          </template>
          <el-tab-pane v-for="(step, index) in supportSteps" :key="step.stepKey" :name="step.stepKey">
            <template #label>
              <span class="step-tab-label">
                <span class="step-tab-no">{{ index + 1 }}</span>
                <span class="step-tab-name">{{ step.name || step.interfaceCode }}</span>
              </span>
            </template>
            <div class="step-card">
              <div class="step-head">
                <el-tag size="small" type="info">SUPPORT</el-tag>
                <span class="step-name">{{ step.name || step.interfaceCode }}</span>
                <span class="step-code">{{ step.interfaceCode }}</span>
              </div>
              <el-input v-model="step.note" type="textarea" :rows="2" placeholder="步骤说明：做什么、什么时候做" />
              <div class="hint-table">
                <div class="hint-head">
                  <span class="hint-title">参数提示（可选）</span>
                  <el-button link type="primary" @click="addHint(step)">添加提示</el-button>
                </div>
                <div v-for="(hint, hintIndex) in step.hints" :key="`${step.stepKey}-${hintIndex}`" class="hint-row">
                  <el-input v-model="hint.arg" placeholder="参数名" />
                  <el-input v-model="hint.from" placeholder="来源提示，如 用户提供" />
                  <el-button link type="danger" @click="step.hints.splice(hintIndex, 1)">移除</el-button>
                </div>
                <div v-if="!step.hints.length" class="hint-empty">未配置参数提示</div>
              </div>
            </div>
          </el-tab-pane>
          <el-tab-pane v-if="target" :name="TARGET_TAB" :closable="false">
            <template #label>
              <span class="step-tab-label">
                <span class="step-tab-no is-target">{{ supportSteps.length + 1 }}</span>
                <span class="step-tab-name">{{ target.name }}</span>
              </span>
            </template>
            <div class="step-card target-step">
              <div class="step-head">
                <el-tag size="small" type="warning">TARGET</el-tag>
                <span class="step-name">{{ target.name }}</span>
                <span class="step-code">{{ target.interfaceCode }}</span>
                <span class="step-actions"><span class="locked">主目标固定在末尾，不可拖动</span></span>
              </div>
              <div class="step-note-readonly">{{ targetNote || '未填写主目标步骤说明' }}</div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </div>
      <div v-if="!supportSteps.length && !target" class="step-empty">
        暂未添加支撑步骤，点击页签栏右侧「+」添加
      </div>
    </div>

    <template #footer>
      <div class="editor-footer">
        <span class="editor-tip">{{ footerTip }}</span>
        <div class="editor-actions">
          <el-button @click="close">取消</el-button>
          <el-button :loading="saving" @click="saveDraft(true)">保存草稿</el-button>
          <el-button type="primary" :loading="checking" :disabled="!target"
                     @click="openPublishCheck">发布检查</el-button>
        </div>
      </div>
    </template>

    <!-- 添加支撑步骤 -->
    <el-dialog v-model="stepDialogVisible" title="添加支撑步骤（只读接口）" width="620px" append-to-body
               :close-on-click-modal="false">
      <el-select v-model="stepForm.interfaceCode" filterable remote :remote-method="searchSupportOptions"
                 :loading="stepLoading" placeholder="搜索已发布只读接口" style="width: 100%">
        <el-option v-for="item in supportOptions" :key="item.interfaceCode"
                   :label="optionLabel(item)" :value="item.interfaceCode" />
      </el-select>
      <div class="import-tip" style="margin-top: 8px">
        只允许添加只读（READ）接口；写接口只能作为主目标，且组内最多一个。
      </div>
      <el-input v-model="stepForm.note" type="textarea" :rows="2" placeholder="步骤说明：做什么、什么时候做"
                style="margin-top: 8px" />
      <template #footer>
        <el-button @click="stepDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmAddStep">添加</el-button>
      </template>
    </el-dialog>

    <GroupPublishCheckDialog v-model:visible="checkVisible" :check="publishCheck" :publishing="publishing"
                             @confirm="confirmPublish" />
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { FullScreen, Plus, ScaleToOriginal } from '@element-plus/icons-vue'
import {
  getGroupEligibility, getGroupPublishCheck, getInterfaceGroup,
  listInterfaceApps, listInterfaceTenants, listInterfaces, publishInterfaceGroup,
  saveInterfaceGroup,
  type AiGroupEligibility, type AiGroupPublishCheck, type AiInterfaceAppOption,
  type AiInterfaceGroupVo, type AiInterfaceVo, type AiTenantOption
} from '@/api/ai'
import { getTenantName } from '@/utils/auth'
import GroupPublishCheckDialog from './GroupPublishCheckDialog.vue'

const props = withDefaults(defineProps<{
  visible: boolean
  groupId?: string
  initialTarget?: AiInterfaceVo | null
  copyFrom?: AiInterfaceGroupVo | null
}>(), {
  groupId: '',
  initialTarget: null,
  copyFrom: null
})

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
  (e: 'saved', group: AiInterfaceGroupVo): void
}>()

interface HintRow {
  arg: string
  from: string
}

interface StepDraft {
  stepKey: string
  interfaceCode: string
  name?: string
  note: string
  hints: HintRow[]
}

const fullscreen = ref(false)
const saving = ref(false)
const checking = ref(false)
const publishing = ref(false)
const checkVisible = ref(false)
const publishCheck = ref<AiGroupPublishCheck | null>(null)

const form = reactive<any>({
  id: '',
  groupCode: '',
  name: '',
  description: '',
  appCode: '',
  tenantCode: '',
  searchKeywords: '',
  status: ''
})
const examplesText = ref('')

const target = ref<AiInterfaceVo | null>(null)
const targetCode = ref('')
const targetNote = ref('')
const targetHints = ref<HintRow[]>([])
const eligibility = ref<AiGroupEligibility | null>(null)
const targetOptions = ref<AiInterfaceVo[]>([])
const targetLoading = ref(false)

const supportSteps = ref<StepDraft[]>([])
const supportOptions = ref<AiInterfaceVo[]>([])
const stepLoading = ref(false)

const tenantOptions = ref<AiTenantOption[]>([])
const appOptions = ref<AiInterfaceAppOption[]>([])
const appSelectOptions = computed<AiInterfaceAppOption[]>(() => {
  const list = appOptions.value.slice()
  // 存量组引用的应用可能已从可选范围移除，保留展示避免保存时被清空
  if (form.appCode && !list.some((app) => app.appCode === form.appCode)) {
    list.unshift({ appCode: form.appCode, appName: form.appCode })
  }
  return list
})
const stepDialogVisible = ref(false)
const stepForm = reactive<{ interfaceCode: string; note: string }>({ interfaceCode: '', note: '' })
const interfaceCache = new Map<string, AiInterfaceVo>()

/** 主目标固定为末尾页签 */
const TARGET_TAB = '__target__'
const activeStepTab = ref('')
const stepTabsWrap = ref<HTMLElement | null>(null)
const dragStepKey = ref('')

const tenantPlaceholder = computed(() =>
  getTenantName() ? `默认当前租户（${getTenantName()}）` : '默认当前租户')

const fieldOverThreshold = computed(() => !!eligibility.value && !eligibility.value.eligible)

const flowPreview = computed(() => {
  const names = supportSteps.value.map((step) => step.name || step.interfaceCode)
  if (target.value) {
    names.push(target.value.name || target.value.interfaceCode)
  }
  return names.length ? names.join(' → ') : '未配置步骤'
})

const footerTip = computed(() => {
  if (!target.value) return '请选择主目标接口'
  if (fieldOverThreshold.value) {
    return `主目标接口需用户填写 ${eligibility.value?.userFilledFieldCount} 个必填字段，超过提示阈值 ${eligibility.value?.maxUserFields}，建议在对话中引导用户到业务页面办理`
  }
  const writeCount = isWrite(target.value.riskLevel) ? 1 : 0
  return `当前为${writeCount ? '单写' : '只读'}能力组，共 ${supportSteps.value.length + 1} 个步骤`
})

watch(() => props.visible, (visible) => {
  if (visible) {
    loadMeta()
    initialize()
    nextTick(applyTabDraggable)
  }
})

/** 页签元素由 ElTabs 渲染，需要手动开启 support 页签的拖拽能力（主目标不可拖） */
watch(
  [() => supportSteps.value.length, () => target.value?.interfaceCode],
  () => nextTick(applyTabDraggable)
)

function applyTabDraggable() {
  const items = stepTabsWrap.value?.querySelectorAll<HTMLElement>('.el-tabs__item')
  if (!items) return
  items.forEach((item) => {
    item.draggable = item.id !== `tab-${TARGET_TAB}`
  })
}

function tabItemFromEvent(event: DragEvent): HTMLElement | null {
  const el = event.target as Element | null
  return (el?.closest?.('.el-tabs__item') as HTMLElement | null) || null
}

function tabStepKey(item: HTMLElement) {
  return item.id.startsWith('tab-') ? item.id.slice(4) : ''
}

function onTabDragStart(event: DragEvent) {
  const item = tabItemFromEvent(event)
  if (!item) return
  const stepKey = tabStepKey(item)
  if (!stepKey || stepKey === TARGET_TAB || !supportSteps.value.some((step) => step.stepKey === stepKey)) {
    event.preventDefault()
    return
  }
  dragStepKey.value = stepKey
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', stepKey)
    // 浏览器默认拖拽图是半透明快照，替换为不透明的克隆节点
    setOpaqueDragImage(event, item)
  }
  item.classList.add('is-dragging')
}

/** 用克隆节点生成不透明拖拽图，避免拖拽过程中页签变透明 */
function setOpaqueDragImage(event: DragEvent, item: HTMLElement) {
  const rect = item.getBoundingClientRect()
  const ghost = item.cloneNode(true) as HTMLElement
  Object.assign(ghost.style, {
    position: 'fixed',
    left: `${rect.left}px`,
    top: `${rect.top}px`,
    width: `${rect.width}px`,
    height: `${rect.height}px`,
    margin: '0',
    padding: '0 12px',
    display: 'inline-flex',
    alignItems: 'center',
    boxSizing: 'border-box',
    background: '#fff',
    border: '1px solid var(--el-color-primary)',
    borderBottom: 'none',
    borderRadius: '4px 4px 0 0',
    boxShadow: '0 -2px 10px rgba(64, 128, 255, 0.18)',
    color: 'var(--el-color-primary)',
    fontSize: '12px',
    opacity: '1',
    pointerEvents: 'none',
    zIndex: '3000'
  })
  document.body.appendChild(ghost)
  event.dataTransfer?.setDragImage(ghost, event.clientX - rect.left, event.clientY - rect.top)
  // 浏览器完成拖拽图快照后移除临时节点
  setTimeout(() => ghost.remove(), 0)
}

function onTabDragOver(event: DragEvent) {
  const fromKey = dragStepKey.value
  if (!fromKey) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
  const item = tabItemFromEvent(event)
  if (!item || item.id === `tab-${TARGET_TAB}`) return
  const overKey = tabStepKey(item)
  if (!overKey || overKey === fromKey) return
  const list = supportSteps.value
  const fromIndex = list.findIndex((step) => step.stepKey === fromKey)
  const overIndex = list.findIndex((step) => step.stepKey === overKey)
  if (fromIndex < 0 || overIndex < 0) return
  // 越过目标页签中线时立即交换位置，拖拽图跟手移动后直接落位
  const rect = item.getBoundingClientRect()
  const midX = rect.left + rect.width / 2
  const crossed = fromIndex < overIndex ? event.clientX > midX : event.clientX < midX
  if (!crossed) return
  const [moved] = list.splice(fromIndex, 1)
  if (!moved) return
  list.splice(overIndex, 0, moved)
}

function onTabDrop(event: DragEvent) {
  if (!dragStepKey.value) return
  // 顺序已在 dragover 中实时交换，这里仅拦截浏览器默认行为并清理状态
  event.preventDefault()
  clearTabDragState()
}

function onTabDragEnd() {
  clearTabDragState()
}

function clearTabDragState() {
  dragStepKey.value = ''
  stepTabsWrap.value?.querySelectorAll('.el-tabs__item').forEach((el) => {
    el.classList.remove('is-dragging')
  })
}

/** Ctrl/Cmd + S 保存草稿 */
function onKeydown(event: KeyboardEvent) {
  if (!props.visible) return
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
    event.preventDefault()
    if (!saving.value) saveDraft(true)
  }
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))

async function loadMeta() {
  if (tenantOptions.value.length) return
  try {
    const [appRes, tenantRes] = await Promise.all([listInterfaceApps(), listInterfaceTenants()])
    appOptions.value = appRes.data || []
    tenantOptions.value = tenantRes.data || []
  } catch (e) {
    appOptions.value = []
    tenantOptions.value = []
  }
}

/** 组编码上限 64，后缀场景需要截断前缀，避免保存时才被后端拒绝 */
function withSuffix(base: string, suffix: string) {
  const value = (base || '').trim()
  return value.slice(0, Math.max(2, 64 - suffix.length)) + suffix
}

function resetForm() {
  Object.assign(form, {
    id: '', groupCode: '', name: '', description: '', appCode: '', tenantCode: '',
    searchKeywords: '', status: ''
  })
  examplesText.value = ''
  target.value = null
  targetCode.value = ''
  targetNote.value = ''
  targetHints.value = []
  eligibility.value = null
  supportSteps.value = []
  targetOptions.value = []
  interfaceCache.clear()
  activeStepTab.value = ''
  publishCheck.value = null
}

async function initialize() {
  resetForm()
  if (props.groupId) {
    await loadGroup(props.groupId)
  } else if (props.copyFrom) {
    await applyGroup(props.copyFrom)
    form.id = ''
    form.status = 'DRAFT'
    form.groupCode = withSuffix(props.copyFrom.groupCode, '_copy')
    form.name = `${props.copyFrom.name}（副本）`
  } else if (props.initialTarget) {
    const row = props.initialTarget
    target.value = row
    targetCode.value = row.interfaceCode
    cacheInterface(row)
    form.groupCode = withSuffix(row.interfaceCode, '_group')
    form.name = `${row.name}办理`
    form.description = `先按需查询前置信息，再执行${row.name}`
    form.appCode = row.appCode
    form.tenantCode = row.tenantCode || ''
    targetNote.value = `执行${row.name}`
    activeStepTab.value = TARGET_TAB
    await loadEligibility(row.id)
  }
}

async function loadGroup(id: string) {
  try {
    const res = await getInterfaceGroup(id)
    await applyGroup(res.data)
  } catch (e) {
    // 已提示
  }
}

async function applyGroup(group: AiInterfaceGroupVo) {
  Object.assign(form, {
    id: group.id,
    groupCode: group.groupCode,
    name: group.name,
    description: group.description,
    appCode: group.appCode,
    tenantCode: group.tenantCode || '',
    searchKeywords: group.searchKeywords || '',
    status: group.status || ''
  })
  examplesText.value = (group.examples || []).join('\n')
  // 目标接口：优先用已发布配置，缺失时用组内摘要兜底展示
  const targetVo = await findInterface(group.targetInterfaceCode)
  target.value = targetVo || fallbackTarget(group)
  targetCode.value = group.targetInterfaceCode
  if (target.value) {
    cacheInterface(target.value)
  }
  const targetStep = (group.steps || []).find((step) => step.role === 'TARGET')
  targetNote.value = targetStep?.note || ''
  targetHints.value = (targetStep?.paramHints || []).map((hint) => ({ ...hint }))
  supportSteps.value = (group.steps || [])
    .filter((step) => step.role === 'SUPPORT')
    .map((step) => {
      const member = (group.members || []).find((item) => item.interfaceCode === step.interfaceCode)
      return {
        stepKey: step.stepKey,
        interfaceCode: step.interfaceCode,
        name: member?.name,
        note: step.note || '',
        hints: (step.paramHints || []).map((hint) => ({ ...hint }))
      }
    })
  activeStepTab.value = supportSteps.value[0]?.stepKey || (target.value ? TARGET_TAB : '')
  if (targetVo?.id) {
    await loadEligibility(targetVo.id)
  }
}

function fallbackTarget(group: AiInterfaceGroupVo): AiInterfaceVo | null {
  if (!group.primaryTarget) return null
  return {
    id: '',
    interfaceCode: group.primaryTarget.interfaceCode,
    name: group.primaryTarget.name || group.primaryTarget.interfaceCode,
    description: '',
    appCode: group.primaryTarget.appCode || group.appCode,
    httpMethod: group.primaryTarget.httpMethod || '',
    path: '',
    riskLevel: group.primaryTarget.riskLevel || 'READ',
    confirmRequired: true,
    inputSchema: [],
    status: group.primaryTarget.status || 'DRAFT'
  }
}

async function findInterface(interfaceCode: string): Promise<AiInterfaceVo | null> {
  if (!interfaceCode) return null
  if (interfaceCache.has(interfaceCode)) return interfaceCache.get(interfaceCode) || null
  try {
    const res = await listInterfaces({ keyword: interfaceCode })
    const matched = (res.data || []).find((item) => item.interfaceCode === interfaceCode)
    if (matched) {
      cacheInterface(matched)
      return matched
    }
  } catch (e) {
    // 忽略
  }
  return null
}

function cacheInterface(item: AiInterfaceVo) {
  interfaceCache.set(item.interfaceCode, item)
  if (item.id) {
    interfaceCache.set(item.id, item)
  }
}

function optionLabel(item: AiInterfaceVo) {
  const risk = riskLabel(item.riskLevel)
  return `${item.name}（${item.interfaceCode}）· ${risk}`
}

function appOptionLabel(app: AiInterfaceAppOption) {
  const label = `${app.appName || app.appCode}（${app.appCode}）`
  return app.tenantCode === 'public' ? `${label} · 公共应用` : label
}

async function searchTargets(keyword: string) {
  targetLoading.value = true
  try {
    const res = await listInterfaces({ status: 'PUBLISHED', keyword })
    const list = res.data || []
    list.forEach(cacheInterface)
    // 保留当前目标，避免远程搜索后选中项丢失展示
    const merged = new Map<string, AiInterfaceVo>()
    if (target.value) merged.set(target.value.interfaceCode, target.value)
    list.forEach((item) => merged.set(item.interfaceCode, item))
    targetOptions.value = Array.from(merged.values())
  } finally {
    targetLoading.value = false
  }
}

async function onTargetChange(code: string) {
  const found = targetOptions.value.find((item) => item.interfaceCode === code)
    || Array.from(interfaceCache.values()).find((item) => item.interfaceCode === code)
  target.value = found || null
  targetCode.value = code || ''
  eligibility.value = null
  if (!found) {
    if (activeStepTab.value === TARGET_TAB) {
      activeStepTab.value = supportSteps.value[0]?.stepKey || ''
    }
    return
  }
  if (!form.appCode) form.appCode = found.appCode
  if (!targetNote.value) targetNote.value = `执行${found.name}`
  if (!activeStepTab.value) activeStepTab.value = TARGET_TAB
  await loadEligibility(found.id)
}

async function loadEligibility(interfaceId?: string) {
  if (!interfaceId) {
    eligibility.value = null
    return
  }
  try {
    const res = await getGroupEligibility(interfaceId)
    eligibility.value = res.data
  } catch (e) {
    eligibility.value = null
  }
}

async function searchSupportOptions(keyword: string) {
  stepLoading.value = true
  try {
    const res = await listInterfaces({ status: 'PUBLISHED', keyword })
    const used = new Set(supportSteps.value.map((step) => step.interfaceCode))
    if (target.value) used.add(target.value.interfaceCode)
    supportOptions.value = (res.data || [])
      .filter((item) => item.riskLevel === 'READ' && !used.has(item.interfaceCode))
  } finally {
    stepLoading.value = false
  }
}

function openStepDialog() {
  stepForm.interfaceCode = ''
  stepForm.note = ''
  supportOptions.value = []
  stepDialogVisible.value = true
  searchSupportOptions('')
}

function confirmAddStep() {
  const item = supportOptions.value.find((option) => option.interfaceCode === stepForm.interfaceCode)
  if (!item) {
    ElMessage.warning('请选择要添加的只读接口')
    return
  }
  cacheInterface(item)
  const stepKey = uniqueStepKey(item.interfaceCode)
  supportSteps.value.push({
    stepKey,
    interfaceCode: item.interfaceCode,
    name: item.name,
    note: stepForm.note,
    hints: []
  })
  activeStepTab.value = stepKey
  stepDialogVisible.value = false
}

function uniqueStepKey(interfaceCode: string) {
  let base = interfaceCode.replace(/[^a-z0-9_]/gi, '_').toLowerCase()
  if (!base) base = 'step'
  let key = base
  let index = 2
  const used = new Set(supportSteps.value.map((step) => step.stepKey))
  while (used.has(key)) {
    key = `${base}_${index++}`
  }
  return key
}

function onStepTabRemove(name: string | number) {
  const index = supportSteps.value.findIndex((step) => step.stepKey === name)
  if (index >= 0) removeStep(index)
}

function removeStep(index: number) {
  const [removed] = supportSteps.value.splice(index, 1)
  if (removed && activeStepTab.value === removed.stepKey) {
    const next = supportSteps.value[index] || supportSteps.value[index - 1]
    activeStepTab.value = next?.stepKey || (target.value ? TARGET_TAB : '')
  }
}

function addHint(holder: StepDraft | 'target') {
  if (holder === 'target') {
    targetHints.value.push({ arg: '', from: '' })
  } else {
    holder.hints.push({ arg: '', from: '' })
  }
}

/** 把主目标接口模型可见的必填字段写入参数提示，避免手工逐个补。 */
function syncTargetHints() {
  if (!target.value) return
  const fields = (target.value.inputSchema || [])
    .filter((field: any) => (field.valueSource == null || field.valueSource === '') && field.required)
  const existing = new Set(targetHints.value.map((hint) => hint.arg))
  fields.forEach((field: any) => {
    if (!field.key || existing.has(field.key)) return
    targetHints.value.push({ arg: field.key, from: '用户提供' })
  })
}

function cleanHints(hints: HintRow[]): HintRow[] {
  return (hints || [])
    .map((hint) => ({ arg: (hint.arg || '').trim(), from: (hint.from || '').trim() }))
    .filter((hint) => hint.arg && hint.from)
}

function buildPayload() {
  const steps = supportSteps.value.map((step, index) => ({
    stepNo: index + 1,
    stepKey: step.stepKey,
    interfaceCode: step.interfaceCode,
    role: 'SUPPORT' as const,
    note: step.note,
    paramHints: cleanHints(step.hints)
  }))
  steps.push({
    stepNo: steps.length + 1,
    stepKey: 'target',
    interfaceCode: target.value?.interfaceCode || '',
    role: 'TARGET' as const,
    note: targetNote.value,
    paramHints: cleanHints(targetHints.value)
  })
  return {
    id: form.id || undefined,
    groupCode: form.groupCode.trim(),
    name: form.name.trim(),
    description: form.description.trim(),
    appCode: form.appCode.trim(),
    tenantCode: form.tenantCode || undefined,
    targetInterfaceCode: target.value?.interfaceCode || '',
    searchKeywords: form.searchKeywords,
    examples: examplesText.value.split('\n').map((item) => item.trim()).filter(Boolean),
    steps
  }
}

function validate(): boolean {
  if (!form.groupCode.trim()) {
    ElMessage.warning('组编码不能为空')
    return false
  }
  if (!form.name.trim()) {
    ElMessage.warning('组名称不能为空')
    return false
  }
  if (!form.description.trim()) {
    ElMessage.warning('业务描述不能为空')
    return false
  }
  if (!target.value) {
    ElMessage.warning('请选择主目标接口')
    return false
  }
  return true
}

async function saveDraft(closeAfter: boolean): Promise<AiInterfaceGroupVo | null> {
  if (!validate()) return null
  saving.value = true
  try {
    const res = await saveInterfaceGroup(buildPayload())
    const group = res.data
    form.id = group.id
    form.status = group.status || 'DRAFT'
    ElMessage.success('已保存草稿')
    emit('saved', group)
    if (closeAfter) {
      emit('update:visible', false)
    }
    return group
  } finally {
    saving.value = false
  }
}

async function openPublishCheck() {
  const group = await saveDraft(false)
  if (!group?.id) return
  checking.value = true
  try {
    const res = await getGroupPublishCheck(group.id)
    publishCheck.value = res.data
    checkVisible.value = true
  } finally {
    checking.value = false
  }
}

async function confirmPublish() {
  if (!form.id) return
  publishing.value = true
  try {
    await publishInterfaceGroup(form.id)
    ElMessage.success('已发布，Agent 将在下一次检索时可见')
    checkVisible.value = false
    emit('saved', { id: form.id, groupCode: form.groupCode, name: form.name } as AiInterfaceGroupVo)
    emit('update:visible', false)
  } finally {
    publishing.value = false
  }
}

function close(value = false) {
  emit('update:visible', value)
}

function isWrite(risk?: string) {
  return risk === 'WRITE' || risk === 'HIGH_RISK'
}

function riskLabel(risk?: string) {
  if (risk === 'WRITE') return '写入'
  if (risk === 'HIGH_RISK') return '高危'
  return '只读'
}

function riskTag(risk?: string) {
  if (risk === 'WRITE') return 'warning'
  if (risk === 'HIGH_RISK') return 'danger'
  return 'success'
}

function statusLabel(status?: string) {
  if (status === 'PUBLISHED') return '已发布'
  if (status === 'OFFLINE') return '已下线'
  return '草稿'
}

function statusTag(status?: string) {
  if (status === 'PUBLISHED') return 'success'
  if (status === 'OFFLINE') return 'info'
  return 'warning'
}
</script>

<style scoped lang="scss">
.dialog-body {
  overflow-x: hidden;
  overflow-y: auto;
  padding-right: 4px;
}

.group-editor-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.group-editor-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.dialog-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
}

.dialog-sub {
  color: #8f959e;
  font-size: 12px;
}

.target-row {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}

.target-card {
  padding: 12px;
  border: 1px solid #e3e9f7;
  border-radius: 10px;
  background: #f8faff;
}

.target-card.is-write {
  border-color: #f6dada;
  background: #fffafa;
}

.target-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.target-name {
  font-size: 14px;
  font-weight: 600;
  color: #2f3a52;
}

.target-code {
  padding: 1px 6px;
  border-radius: 6px;
  background: #eef2f9;
  color: #7c879c;
  font-size: 11px;
  font-family: Consolas, Monaco, monospace;
}

.target-app {
  color: #98a1b3;
  font-size: 12px;
}

.target-extra {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin-top: 6px;
  color: #667085;
  font-size: 12px;
}

.warn-text {
  color: #d9822b;
}

.eligibility {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  color: #2f8f5b;
  font-size: 12px;
}

.eligibility.over-threshold {
  color: #d9822b;
}

.target-note {
  margin-top: 10px;
}

.hint-title {
  color: #606266;
  font-size: 12px;
}

.hint-table {
  margin-top: 8px;
}

.hint-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 4px;
}

.hint-row {
  display: grid;
  grid-template-columns: 1fr 2fr auto;
  gap: 8px;
  margin-bottom: 6px;
}

.hint-empty {
  color: #a6adba;
  font-size: 12px;
}

.target-warn {
  margin-top: 8px;
  color: #d9822b;
  font-size: 12px;
  line-height: 1.6;
}

.target-empty {
  padding: 20px;
  border: 1px dashed #dcdfe6;
  border-radius: 10px;
  color: #a6adba;
  font-size: 13px;
  text-align: center;
}

.flow-preview {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #f4f7fd;
  font-size: 12px;
  color: #3b5bdb;
}

.flow-label {
  color: #98a1b3;
}

.flow-tip {
  margin-left: auto;
  color: #98a1b3;
}

.step-count {
  margin-left: 8px;
  color: #8f959e;
  font-size: 12px;
  font-weight: 400;
}

.step-tabs {
  :deep(.el-tabs__header) {
    margin-bottom: 8px;
  }

  :deep(.el-tabs__item) {
    padding: 0 12px;
    font-size: 12px;
    cursor: grab;
  }

  :deep(.el-tabs__item[draggable='false']) {
    cursor: default;
  }

  :deep(.el-tabs__item.is-dragging) {
    opacity: 0.4;
  }
}

.step-tab-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 200px;
}

.step-tab-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  padding: 0 3px;
  border-radius: 8px;
  background: #eef2f9;
  color: #5a6579;
  font-size: 10px;
}

.step-tab-no.is-target {
  background: #fdf1e2;
  color: #c47a1e;
}

.step-tab-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.step-empty {
  padding: 12px 0;
  color: #a6adba;
  font-size: 12px;
}

.step-card {
  padding: 10px 12px;
  border: 1px solid #e9eef9;
  border-radius: 10px;
  background: #fff;
}

.step-card.target-step {
  border-color: #f7d9b5;
  background: #fffdf8;
}

.step-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}

.step-name {
  font-size: 13px;
  font-weight: 600;
  color: #33405a;
}

.step-code {
  color: #98a1b3;
  font-size: 11px;
  font-family: Consolas, Monaco, monospace;
}

.step-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 4px;
}

.step-actions .locked {
  color: #d9822b;
  font-size: 11px;
}

.step-note-readonly {
  color: #667085;
  font-size: 12px;
}

.editor-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.editor-tip {
  color: #8f959e;
  font-size: 12px;
}

.editor-actions {
  display: flex;
  gap: 8px;
}
</style>
