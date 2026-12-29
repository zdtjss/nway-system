<template>
  <div class="group-panel">
    <div class="toolbar">
      <el-form :inline="true">
        <el-form-item label="应用">
          <el-select v-model="query.appCode" clearable filterable placeholder="全部" style="width: 170px">
            <el-option v-for="app in apps" :key="app.appCode" :label="app.appName || app.appCode"
                       :value="app.appCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="租户">
          <el-select v-model="query.tenantCode" clearable filterable placeholder="全部" style="width: 150px">
            <el-option v-for="tenant in tenantOptions" :key="tenant.tenantCode"
                       :label="tenant.tenantName || tenant.tenantCode" :value="tenant.tenantCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable placeholder="全部" style="width: 120px">
            <el-option label="草稿" value="DRAFT" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已下线" value="OFFLINE" />
          </el-select>
        </el-form-item>
        <el-form-item label="关键字">
          <el-input v-model="query.keyword" clearable placeholder="编码/名称/成员接口" style="width: 210px"
                    @keyup.enter="loadGroups" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="loadGroups">查询</el-button>
        </el-form-item>
      </el-form>
      <div class="toolbar-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">新建接口组</el-button>
      </div>
    </div>

    <div class="table-wrap">
      <el-table v-loading="loading" :data="groups" stripe border height="100%" style="width: 100%"
                empty-text="接口组用于把多个接口组合成一个业务说明书：1 个主目标 + N 个只读支撑步骤">
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="expand-body">
              <div class="expand-desc">{{ row.description }}</div>
              <div class="step-chain">
                <template v-for="(member, index) in row.members || []" :key="member.stepKey || index">
                  <span v-if="index" class="chain-arrow">→</span>
                  <span class="chain-item" :class="{ 'is-write': member.write }">
                    {{ member.name || member.interfaceCode }}
                    <em>{{ member.role === 'TARGET' ? '主目标' : '只读' }}</em>
                    <em v-if="member.status && member.status !== 'PUBLISHED'" class="is-offline">不可用</em>
                  </span>
                </template>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="名称" min-width="150">
          <template #default="{ row }">
            <div class="name-cell">
              <span class="name-text">{{ row.name }}</span>
              <span class="code-text">{{ row.groupCode }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="主目标接口" min-width="150">
          <template #default="{ row }">
            <template v-if="row.primaryTarget">
              <span class="name-text">{{ row.primaryTarget.name || row.primaryTarget.interfaceCode }}</span>
              <el-tag size="small" :type="riskTag(row.primaryTarget.riskLevel)" class="ml6">
                {{ riskLabel(row.primaryTarget.riskLevel) }}
              </el-tag>
              <div class="code-text">{{ row.primaryTarget.interfaceCode }}</div>
              <el-tag v-if="row.primaryTarget.status && row.primaryTarget.status !== 'PUBLISHED'"
                      size="small" type="warning">主目标接口未发布</el-tag>
            </template>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="步骤" min-width="250">
          <template #default="{ row }">
            <span class="chain-text">{{ chainText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="写操作" width="90">
          <template #default="{ row }">
            <el-tag v-if="row.writeCount" size="small" type="warning">1 个写操作（提交时确认）</el-tag>
            <el-tag v-else size="small" type="info">只读</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="应用" width="130">
          <template #default="{ row }">
            <span>{{ appLabel(row.appCode) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="statusTag(row.status)">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="version" label="版本" width="70" />
        <el-table-column prop="modifiedTime" label="更新时间" width="175" />
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编排</el-button>
            <el-button link type="primary" @click="copyGroup(row)">复制</el-button>
            <el-button link type="primary" @click="openCoverage(row)">权限</el-button>
            <el-button v-if="row.status !== 'PUBLISHED'" link type="success" @click="publish(row)">发布</el-button>
            <el-button v-else link type="warning" @click="offline(row)">下线</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="pager">
      <span class="total">共 {{ groups.length }} 个接口组 · 组是业务说明书，删除组不影响接口</span>
    </div>

    <InterfaceGroupEditor v-model:visible="editorVisible" :group-id="editingId" :initial-target="initialTarget"
                          :copy-from="copySource" @saved="onSaved" />

    <GroupPermissionCoverageDialog v-model:visible="coverageVisible" :group-name="coverageGroupName"
                                   :coverage="coverage" :loading="coverageLoading" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  deleteInterfaceGroup, getGroupPermissionCoverage, getInterfaceGroup, listInterfaceApps, listInterfaceGroups,
  listInterfaceTenants, offlineInterfaceGroup, publishInterfaceGroup,
  type AiGroupPermissionCoverage, type AiInterfaceGroupVo, type AiInterfaceVo, type AiTenantOption
} from '@/api/ai'
import InterfaceGroupEditor from './InterfaceGroupEditor.vue'
import GroupPermissionCoverageDialog from './GroupPermissionCoverageDialog.vue'

const loading = ref(false)
const groups = ref<AiInterfaceGroupVo[]>([])
const query = reactive({ status: '', keyword: '', appCode: '', tenantCode: '' })

const apps = ref<Array<{ appCode: string; appName: string }>>([])
const tenantOptions = ref<AiTenantOption[]>([])

const editorVisible = ref(false)
const editingId = ref('')
const initialTarget = ref<AiInterfaceVo | null>(null)
const copySource = ref<AiInterfaceGroupVo | null>(null)

const coverageVisible = ref(false)
const coverageLoading = ref(false)
const coverageGroupName = ref('')
const coverage = ref<AiGroupPermissionCoverage | null>(null)

onMounted(() => {
  loadGroups()
  loadMeta()
})

async function loadMeta() {
  try {
    const [appRes, tenantRes] = await Promise.all([
      listInterfaceApps(),
      listInterfaceTenants()
    ])
    apps.value = (appRes.data || []).map((app) => ({ appCode: app.appCode, appName: app.appName }))
    tenantOptions.value = tenantRes.data || []
  } catch (e) {
    // 下拉不可用时保留表内展示
  }
}

async function loadGroups() {
  loading.value = true
  try {
    const res = await listInterfaceGroups({ ...query })
    groups.value = res.data || []
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = ''
  initialTarget.value = null
  copySource.value = null
  editorVisible.value = true
}

function openEdit(row: AiInterfaceGroupVo) {
  editingId.value = row.id
  initialTarget.value = null
  copySource.value = null
  editorVisible.value = true
}

async function copyGroup(row: AiInterfaceGroupVo) {
  try {
    const res = await getInterfaceGroup(row.id)
    editingId.value = ''
    initialTarget.value = null
    copySource.value = res.data
    editorVisible.value = true
  } catch (e) {
    // 已提示
  }
}

/** 权限覆盖诊断：按「角色 × 成员接口」查看授权矩阵 */
async function openCoverage(row: AiInterfaceGroupVo) {
  coverageGroupName.value = row.name
  coverage.value = null
  coverageVisible.value = true
  coverageLoading.value = true
  try {
    const res = await getGroupPermissionCoverage(row.id)
    coverage.value = res.data
  } finally {
    coverageLoading.value = false
  }
}

async function publish(row: AiInterfaceGroupVo) {
  try {
    await ElMessageBox.confirm(`发布接口组「${row.name}」？发布后 Agent 将在下一次检索时可见。`, '发布确认',
      { type: 'warning' })
    await publishInterfaceGroup(row.id)
    ElMessage.success('已发布')
    await loadGroups()
  } catch (e) {
    // 取消
  }
}

async function offline(row: AiInterfaceGroupVo) {
  try {
    await ElMessageBox.confirm(`下线接口组「${row.name}」？成员接口状态不受影响。`, '下线确认',
      { type: 'warning' })
    await offlineInterfaceGroup(row.id)
    ElMessage.success('已下线')
    await loadGroups()
  } catch (e) {
    // 取消
  }
}

async function remove(row: AiInterfaceGroupVo) {
  try {
    await ElMessageBox.confirm(`删除接口组「${row.name}」？删除组不会删除成员接口。`, '删除',
      { type: 'warning' })
    await deleteInterfaceGroup(row.id)
    await loadGroups()
  } catch (e) {
    // 取消
  }
}

function onSaved() {
  loadGroups()
}

function chainText(row: AiInterfaceGroupVo) {
  const members = row.members || []
  if (!members.length) return '-'
  return members.map((member) => member.name || member.interfaceCode).join(' → ')
}

function appLabel(appCode?: string) {
  if (!appCode) return '-'
  const app = apps.value.find((item) => item.appCode === appCode)
  return app ? (app.appName || app.appCode) : appCode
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

/** 接口列表行入口：以此接口为主目标新建组 */
function openCreateFromInterface(row: AiInterfaceVo) {
  editingId.value = ''
  copySource.value = null
  initialTarget.value = row
  editorVisible.value = true
}

defineExpose({ openCreateFromInterface, loadGroups })
</script>

<style scoped>
.group-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
}

.toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 10px;
}

.toolbar-actions {
  display: flex;
  gap: 8px;
}

.table-wrap {
  flex: 1;
  min-height: 0;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
}

.total {
  color: #8f959e;
  font-size: 12px;
}

.name-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.name-text {
  color: #2f3a52;
  font-weight: 600;
}

.code-text {
  color: #98a1b3;
  font-size: 11px;
  font-family: Consolas, Monaco, monospace;
}

.chain-text {
  color: #5a6579;
  font-size: 12px;
}

.expand-body {
  padding: 8px 16px 12px;
}

.expand-desc {
  margin-bottom: 8px;
  color: #5a6579;
  font-size: 13px;
}

.step-chain {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.chain-item {
  padding: 2px 8px;
  border: 1px solid #e3e9f7;
  border-radius: 999px;
  color: #2f3a52;
  font-size: 12px;
}

.chain-item.is-write {
  border-color: #f6dada;
  color: #c43737;
}

.chain-item em {
  margin-left: 4px;
  color: #98a1b3;
  font-style: normal;
  font-size: 10.5px;
}

.chain-arrow {
  color: #b4bccc;
  font-size: 12px;
}

.chain-item em.is-offline {
  color: #e6a23c;
  font-weight: 600;
}

.ml6 {
  margin-left: 6px;
}

.el-button+.el-button {
  margin-left: 6px;
}
</style>
