<template>
    <div style="width: 98%; margin: 10px auto;">
        <el-card shadow="never" class="status-card">
            <div class="status-head">
                <div class="status-title">
                    <span class="label">当前配置源</span>
                    <el-tag :type="status.source === 'db' ? 'success' : 'warning'" size="small">
                        {{ status.sourceName || '-' }}（{{ status.source || '-' }}）
                    </el-tag>
                    <el-tag v-if="status.dbAvailable === false" type="danger" size="small">DB 不可用</el-tag>
                    <el-tag v-if="status.loaded === false" type="danger" size="small">配置未加载</el-tag>
                </div>
                <div class="status-actions">
                    <el-select v-model="targetSource" size="small" style="width: 130px">
                        <el-option
                            v-for="item in status.sources"
                            :key="item.type"
                            :label="item.name"
                            :value="item.type"
                        />
                    </el-select>
                    <el-button v-if="auth.hasPermission('config_center:edit')" size="small" :disabled="targetSource === status.source" @click="handleSwitchSource">切换</el-button>
                    <el-button v-if="auth.hasPermission('config_center:edit')" size="small" :icon="Refresh" @click="handleReload">重新加载</el-button>
                    <el-checkbox v-model="forceImport" size="small" :disabled="!canWrite">覆盖已有值</el-checkbox>
                    <el-button v-if="auth.hasPermission('config_center:create')" size="small" type="primary" :icon="Upload" :disabled="!canWrite" @click="handleImportEnv">
                        从环境导入
                    </el-button>
                </div>
            </div>
            <div class="status-meta">
                <span>最近加载：{{ formatTime(status.loadedAt) }}</span>
                <span>快照 hash：{{ shortHash(status.hash) }}</span>
            </div>
            <el-alert v-if="status.warning" :title="status.warning" type="warning" show-icon :closable="false" style="margin-top: 10px" />
            <el-alert v-if="!canWrite" title="当前配置源非数据库或当前账号非超级管理员，配置只读。" type="info" show-icon :closable="false" style="margin-top: 10px" />
        </el-card>

        <el-card shadow="never" class="status-card" style="margin-top: 10px">
            <div class="status-head">
                <div class="status-title">
                    <span class="label">JWT 签名密钥</span>
                    <el-radio-group v-model="jwtScope" size="small" @change="loadJwtStatus">
                        <el-radio-button value="USER">用户</el-radio-button>
                        <el-radio-button value="OPEN">开放平台</el-radio-button>
                    </el-radio-group>
                    <el-tag size="small" type="info">版本 {{ jwtStatus.version }}</el-tag>
                    <el-tag v-if="jwtStatus.activeKid" size="small" type="success">ACTIVE {{ shortHash(jwtStatus.activeKid) }}</el-tag>
                </div>
                <div class="status-actions">
                    <el-select v-model="jwtAlg" size="small" style="width: 100px">
                        <el-option label="RS256" value="RS256" />
                        <el-option label="ES256" value="ES256" />
                    </el-select>
                    <el-button size="small" :disabled="!canWrite" @click="handlePrepare">准备新密钥</el-button>
                    <el-button size="small" type="danger" :disabled="!canWrite" @click="handleEmergencyRotate">应急轮换</el-button>
                </div>
            </div>
            <el-table :data="jwtStatus.keys" size="small" border style="width: 100%">
                <el-table-column prop="kid" label="kid" min-width="260" show-overflow-tooltip />
                <el-table-column prop="alg" label="算法" width="90" />
                <el-table-column label="状态" width="110">
                    <template #default="{ row }">
                        <el-tag size="small" :type="jwtStatusTag(row.status)">{{ jwtStatusLabel(row.status) }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column prop="activateAt" label="激活时间" width="170" />
                <el-table-column prop="retireAt" label="计划退役" width="170" />
                <el-table-column label="操作" width="180">
                    <template #default="{ row }">
                        <el-button v-if="row.status === 'PREPARED'" link type="primary" :disabled="!canWrite" @click="handleActivate(row)">激活</el-button>
                        <el-button v-if="row.status === 'PREVIOUS'" link type="warning" :disabled="!canWrite" @click="handleRollback(row)">回滚</el-button>
                        <el-button v-if="row.status !== 'ACTIVE' && row.status !== 'RETIRED'" link type="danger" :disabled="!canWrite" @click="handleRetire(row)">退役</el-button>
                    </template>
                </el-table-column>
            </el-table>
        </el-card>

        <el-tabs v-model="activeGroup" type="border-card" style="margin-top: 10px" @tab-change="handleGroupChange">
            <el-tab-pane v-for="tab in groupTabs" :key="tab.value" :label="tab.label" :name="tab.value" />
        </el-tabs>

        <el-table :data="items" stripe border style="width: 100%">
            <el-table-column prop="configKey" label="配置键" width="280" show-overflow-tooltip />
            <el-table-column prop="configName" label="配置名称" width="180" show-overflow-tooltip />
            <el-table-column label="生效值" min-width="220" show-overflow-tooltip>
                <template #default="{ row }">
                    <template v-if="row.sensitive">
                        <el-tag v-if="row.valueConfigured" size="small" type="success">已配置</el-tag>
                        <el-tag v-else size="small" type="info">未配置</el-tag>
                    </template>
                    <span v-else>{{ row.effectiveValue === null || row.effectiveValue === '' ? '-' : row.effectiveValue }}</span>
                </template>
            </el-table-column>
            <el-table-column label="来源" width="100">
                <template #default="{ row }">
                    <el-tag size="small" :type="sourceTagType(row.effectiveSource)">
                        {{ sourceLabel(row.effectiveSource) }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column label="类型" width="90">
                <template #default="{ row }">{{ valueTypeLabel(row.valueType) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="110">
                <template #default="{ row }">
                    <el-tag v-if="!row.editable" size="small" type="info">重启生效</el-tag>
                    <el-tag v-else-if="row.overridden" size="small" type="success">已覆盖</el-tag>
                    <span v-else>-</span>
                </template>
            </el-table-column>
            <el-table-column prop="remark" label="说明" min-width="220" show-overflow-tooltip />
            <el-table-column prop="modifiedTime" label="更新时间" width="170">
                <template #default="{ row }">{{ formatTime(row.modifiedTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="150" fixed="right">
                <template #default="{ row }">
                    <el-button v-if="row.editable && auth.hasPermission('config_center:edit')" link type="primary" :disabled="!canWrite" @click="openEdit(row)">编辑</el-button>
                    <el-button v-if="row.editable && row.overridden && auth.hasPermission('config_center:edit')" link type="danger" :disabled="!canWrite" @click="handleReset(row)">
                        恢复默认
                    </el-button>
                </template>
            </el-table-column>
        </el-table>

        <el-dialog v-model="editVisible" title="编辑配置" width="620px" destroy-on-close>
            <el-form :model="editForm" label-width="100px">
                <el-form-item label="配置键">
                    <el-input v-model="editForm.configKey" disabled />
                </el-form-item>
                <el-form-item label="配置名称">
                    <el-input v-model="editForm.configName" disabled />
                </el-form-item>
                <el-form-item label="生效值">
                    <el-switch v-if="editForm.valueType === 'BOOLEAN'" v-model="editForm.boolValue" />
                    <el-input
                        v-else-if="editForm.valueType === 'LIST'"
                        v-model="editForm.value"
                        type="textarea"
                        :rows="4"
                        placeholder="逗号分隔"
                    />
                    <el-input
                        v-else
                        v-model="editForm.value"
                        :type="editForm.sensitive ? 'password' : 'text'"
                        :show-password="editForm.sensitive"
                        :placeholder="editForm.sensitive ? '留空表示不修改' : ''"
                    />
                </el-form-item>
                <el-form-item label="说明">
                    <span>{{ editForm.remark || '-' }}</span>
                </el-form-item>
                <el-form-item v-if="editForm.sensitive">
                    <span class="tip">敏感配置不会回显明文；留空保存表示保持原值。</span>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="editVisible = false">取消</el-button>
                <el-button v-if="auth.hasPermission('config_center:edit')" type="primary" :loading="saving" @click="submitEdit">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<script setup>
import { computed, onActivated, onMounted, ref } from 'vue'
import { Refresh, Upload } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { importEnv, list, reload, reset, save, sourceStatus, switchSource } from '@/api/configCenter'
import { activateKey, emergencyRotate, jwtKeyStatus, prepareKey, retireKey, rollbackKey } from '@/api/jwtKey'
import auth from '@/js/auth.js'

const status = ref({
    source: '',
    sourceName: '',
    hash: '',
    loadedAt: '',
    dbAvailable: null,
    warning: null,
    loaded: false,
    sources: []
})
const items = ref([])
const activeGroup = ref('jwt')
const targetSource = ref('db')

const groupTabs = [
    { value: 'startup', label: '启动配置' },
    { value: 'jwt', label: 'JWT' },
    { value: 'login', label: '登录' },
    { value: 'file', label: '文件' },
    { value: 'ai', label: 'AI' },
    { value: 'message', label: '消息' },
    { value: 'security', label: '安全' }
]

const canWrite = computed(() => status.value.source === 'db' && auth.isSuperAdmin())
const forceImport = ref(false)

const jwtScope = ref('USER')
const jwtAlg = ref('RS256')
const jwtStatus = ref({
    scope: 'USER',
    version: 0,
    activeKid: null,
    preparedKid: null,
    previousKid: null,
    keys: []
})

const editVisible = ref(false)
const saving = ref(false)
const editForm = ref({
    configKey: '',
    configName: '',
    valueType: 'STRING',
    sensitive: false,
    remark: '',
    version: null,
    value: '',
    boolValue: false
})

let mountedOnce = false
onMounted(() => {
    mountedOnce = true
    loadAll()
})
onActivated(() => {
    if (!mountedOnce) {
        loadAll()
    }
    mountedOnce = false
})

function loadAll() {
    loadGroupItems(activeGroup.value)
    sourceStatus().then((res) => {
        if (res.code === 200 && res.data) {
            status.value = res.data
            targetSource.value = res.data.source || 'db'
        }
    })
    loadJwtStatus()
}

/** 只加载当前页签分组的配置，切换页签时按需请求 */
function loadGroupItems(group) {
    list(group).then((res) => {
        if (res.code !== 200) {
            ElMessage.error(res.msg || '加载配置失败')
            return
        }
        // 快速切换页签时丢弃过期响应
        if (group === activeGroup.value) {
            items.value = res.data || []
        }
    })
}

function handleGroupChange(group) {
    items.value = []
    loadGroupItems(group)
}

function loadJwtStatus() {
    // 密钥状态仅超管可读，非超管不发起请求，避免 403 提示
    if (!auth.isSuperAdmin()) {
        return
    }
    jwtKeyStatus(jwtScope.value)
        .then((res) => {
            if (res.code === 200 && res.data) {
                jwtStatus.value = res.data
            } else {
                ElMessage.error(res.msg || '加载 JWT 密钥失败')
            }
        })
        .catch(() => {})
}

function jwtStatusTag(status) {
    return {
        ACTIVE: 'success',
        PREPARED: 'warning',
        PREVIOUS: 'info',
        RETIRED: 'danger'
    }[status] || 'info'
}

function jwtStatusLabel(status) {
    return {
        ACTIVE: '生效中',
        PREPARED: '待激活',
        PREVIOUS: '旧版保留',
        RETIRED: '已退役'
    }[status] || status || '-'
}

function afterJwtAction(res, message) {
    if (res && res.code === 200) {
        ElMessage.success(message)
        loadJwtStatus()
    } else if (res) {
        ElMessage.error(res.msg || '操作失败')
    }
}

function handlePrepare() {
    ElMessageBox.confirm(`确定为「${jwtScope.value}」作用域准备新的 ${jwtAlg.value} 密钥？`, '准备新密钥', { type: 'warning' })
        .then(() => prepareKey(jwtScope.value, jwtAlg.value))
        .then((res) => afterJwtAction(res, '新密钥已准备，公钥已进入 JWKS'))
        .catch(() => {})
}

function handleEmergencyRotate() {
    ElMessageBox.confirm(
        '应急轮换会立即生成并激活新密钥，旧 ACTIVE 密钥直接退役，存量 Token 将立即失效。是否继续？',
        '应急轮换',
        { type: 'error' }
    )
        .then(() => emergencyRotate(jwtScope.value, jwtAlg.value))
        .then((res) => afterJwtAction(res, '应急轮换完成'))
        .catch(() => {})
}

function handleActivate(row) {
    ElMessageBox.confirm(
        `确定激活密钥 ${row.kid}？旧 ACTIVE 将进入 PREVIOUS 并按宽限期保留验签。`,
        '激活密钥',
        { type: 'warning' }
    )
        .then(() => activateKey(jwtScope.value, row.kid, false))
        .then((res) => afterJwtAction(res, '密钥已激活'))
        .catch(() => {})
}

function handleRetire(row) {
    ElMessageBox.confirm(`确定退役密钥 ${row.kid}？退役后该密钥不再参与验签。`, '退役密钥', { type: 'warning' })
        .then(() => retireKey(jwtScope.value, row.kid))
        .then((res) => afterJwtAction(res, '密钥已退役'))
        .catch(() => {})
}

function handleRollback(row) {
    ElMessageBox.confirm(`确定回滚到密钥 ${row.kid}？当前 ACTIVE 将进入 PREVIOUS。`, '回滚密钥', { type: 'warning' })
        .then(() => rollbackKey(jwtScope.value, row.kid))
        .then((res) => afterJwtAction(res, '密钥已回滚'))
        .catch(() => {})
}

function openEdit(row) {
    const booleanValue = String(row.effectiveValue ?? '').toLowerCase()
    editForm.value = {
        configKey: row.configKey,
        configName: row.configName,
        valueType: row.valueType,
        sensitive: row.sensitive,
        remark: row.remark,
        version: row.version,
        value: row.sensitive ? '' : (row.effectiveValue ?? ''),
        boolValue: ['true', '1', 'yes', 'on'].includes(booleanValue)
    }
    editVisible.value = true
}

function submitEdit() {
    let configValue
    if (editForm.value.valueType === 'BOOLEAN') {
        configValue = editForm.value.boolValue ? 'true' : 'false'
    } else {
        configValue = editForm.value.value ?? ''
    }
    if (editForm.value.sensitive && configValue === '') {
        configValue = '__UNCHANGED__'
    }
    confirmSigningAlgSwitch(configValue).then((confirmed) => {
        if (!confirmed) {
            return
        }
        saving.value = true
        save({
            configKey: editForm.value.configKey,
            configValue,
            version: editForm.value.version
        }).then((res) => {
            if (res.code === 200) {
                if (res.data === false) {
                    ElMessage.warning('内容未变更')
                } else {
                    ElMessage.success('已保存并热更')
                }
                editVisible.value = false
                loadAll()
            } else {
                ElMessage.error(res.msg || '保存失败')
            }
        }).finally(() => {
            saving.value = false
        })
    })
}

/**
 * HS → RS256/ES256 前做前置检查与二次确认：没有 ACTIVE 密钥时明确提示，后端仍会兜底拒绝。
 */
async function confirmSigningAlgSwitch(nextValue) {
    if (editForm.value.configKey !== 'nway.jwt.signing-alg') {
        return true
    }
    const current = items.value.find((item) => item.configKey === 'nway.jwt.signing-alg')?.effectiveValue || 'HS256'
    const currentIsHs = String(current).toUpperCase().startsWith('HS')
    const nextIsAsymmetric = ['RS256', 'ES256'].includes(String(nextValue).toUpperCase())
    if (!currentIsHs || !nextIsAsymmetric) {
        return true
    }
    let activeKid = jwtStatus.value.scope === 'USER' ? jwtStatus.value.activeKid : null
    if (!activeKid) {
        try {
            const res = await jwtKeyStatus('USER')
            activeKid = res?.data?.activeKid || null
        } catch (e) {
            activeKid = null
        }
    }
    const detail = activeKid
        ? `USER 作用域 ACTIVE 密钥：${activeKid}。`
        : 'USER 作用域没有 ACTIVE 密钥，切换后登录/续期会失败，请先准备并激活密钥。'
    try {
        await ElMessageBox.confirm(
            `${detail}确认从 HS 切换到 ${nextValue}？请同时确认 workflow / OA / BFF 均已支持 JWKS 验签。`,
            '切换非对称签发',
            { type: activeKid ? 'warning' : 'error' }
        )
        return true
    } catch (e) {
        return false
    }
}

function handleReset(row) {
    ElMessageBox.confirm(`确定恢复配置「${row.configName}」的默认值？`, '恢复默认', { type: 'warning' })
        .then(() => reset(row.configKey))
        .then((res) => {
            if (res && res.code === 200) {
                ElMessage.success('已恢复默认值')
                loadAll()
            } else if (res) {
                ElMessage.error(res.msg || '恢复失败')
            }
        })
        .catch(() => {})
}

function handleReload() {
    reload().then((res) => {
        if (res.code === 200) {
            ElMessage.success('已重新加载')
            loadAll()
        } else {
            ElMessage.error(res.msg || '重新加载失败')
        }
    })
}

function handleImportEnv() {
    const force = forceImport.value
    const message = force
        ? '将覆盖已有 DB 覆盖值（JWT 密钥始终跳过），是否继续？'
        : '将只导入缺失的非敏感配置（已有覆盖与 JWT 密钥跳过），是否继续？'
    ElMessageBox.confirm(message, '从环境导入', { type: force ? 'warning' : 'info' })
        .then(() => importEnv(force))
        .then((res) => {
            if (res && res.code === 200) {
                const data = res.data || { inserted: 0, updated: 0, skipped: 0, skippedKeys: [] }
                ElMessage.success(`新增 ${data.inserted} 项，更新 ${data.updated} 项，跳过 ${data.skipped} 项`)
                loadAll()
            } else if (res) {
                ElMessage.error(res.msg || '导入失败')
            }
        })
        .catch(() => {})
}

function handleSwitchSource() {
    const target = targetSource.value
    if (target === status.value.source) {
        return
    }
    const targetName = (status.value.sources || []).find((item) => item.type === target)?.name || target
    ElMessageBox.confirm(`确定将配置源切换为「${targetName}」？`, '切换配置源', { type: 'warning' })
        .then(() => switchSource(target))
        .then((res) => {
            if (res && res.code === 200) {
                ElMessage.success('配置源已切换')
                loadAll()
            } else if (res) {
                ElMessage.error(res.msg || '切换失败')
            }
        })
        .catch(() => {})
}

function sourceLabel(source) {
    return {
        db: '数据库',
        env: '环境变量',
        apollo: 'Apollo',
        nacos: 'Nacos',
        default: '默认值'
    }[source] || source || '-'
}

function valueTypeLabel(valueType) {
    return {
        STRING: '字符串',
        INT: '整数',
        LONG: '长整数',
        BOOLEAN: '布尔',
        LIST: '列表'
    }[valueType] || valueType || '-'
}

function sourceTagType(source) {
    return { db: 'success', env: 'warning', default: 'info' }[source] || 'info'
}

function formatTime(value) {
    if (!value) {
        return '-'
    }
    const date = new Date(value)
    return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

function shortHash(hash) {
    return hash ? `${hash.substring(0, 12)}...` : '-'
}
</script>

<style scoped>
.status-card {
    margin-bottom: 10px;
}

.status-head {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.status-title {
    display: flex;
    align-items: center;
    gap: 8px;
}

.status-title .label {
    font-weight: 600;
}

.status-actions {
    display: flex;
    align-items: center;
    gap: 8px;
}

.status-meta {
    display: flex;
    gap: 24px;
    margin-top: 10px;
    color: #606266;
    font-size: 13px;
}

.tip {
    color: #909399;
    font-size: 12px;
}
</style>
