<template>
    <div style="width: 98%;margin: 10px auto;">
        <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap;">
            <el-input v-model="queryParam.title" placeholder="标题" clearable style="width: 170px" @keyup.enter="onSearch" />
            <el-input v-model="queryParam.senderName" placeholder="发送人" clearable style="width: 150px" @keyup.enter="onSearch" />
            <el-select v-model="queryParam.status" placeholder="消息状态" clearable style="width: 140px" @change="onSearch">
                <el-option v-for="opt in statusOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
            <el-date-picker v-model="queryParam.createTimeBegin" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="开始时间" style="width: 190px" />
            <el-date-picker v-model="queryParam.createTimeEnd" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="结束时间" style="width: 190px" />
            <el-button :icon="Search" @click="onSearch">查询</el-button>
            <el-button :icon="Refresh" @click="loadData">刷新</el-button>
            <el-button v-if="auth.hasPermission('message:create')" :icon="Promotion" type="primary" @click="openSendDialog()">
                发送消息
            </el-button>
        </div>

        <el-table :data="tableData" stripe style="width: 100%">
            <el-table-column prop="title" label="标题" width="220" show-overflow-tooltip />
            <el-table-column label="状态" width="110">
                <template #default="scope">
                    <el-tag :type="statusTagType(scope.row.status)" size="small">{{ statusLabel(scope.row.status) }}</el-tag>
                </template>
            </el-table-column>
            <el-table-column label="发件人" width="180">
                <template #default="scope">
                    <span>{{ scope.row.senderName }} &nbsp;&nbsp;{{ scope.row.senderId }}</span>
                </template>
            </el-table-column>
            <el-table-column label="渠道" width="240">
                <template #default="scope">
                    <el-tag v-for="ch in scope.row.channels" :key="ch" size="small" style="margin-right: 4px;">
                        {{ channelLabel(ch) }}{{ scope.row.popup && ch === 'inbox' ? '(弹窗)' : '' }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column prop="receiverCount" label="接收人数" width="90" />
            <el-table-column prop="readCount" label="已读数" width="80" />
            <el-table-column prop="sendTime" label="发送时间" width="170" />
            <el-table-column prop="tenantName" label="租户" width="110">
                <template #default="scope">
                    <el-tag v-if="scope.row.tenantName" size="small" type="info">{{ scope.row.tenantName }}</el-tag>
                </template>
            </el-table-column>
            <el-table-column label="操作" width="320" fixed="right">
                <template #default="scope">
                    <el-button link @click="showDetail(scope.row.messageId)">详情</el-button>
                    <el-button link @click="showSendLogs(scope.row.messageId)">发送日志</el-button>
                    <el-button v-if="scope.row.status === 'DRAFT' && auth.hasPermission('message:edit')" link type="primary"
                        @click="openSendDialog(scope.row.messageId)">编辑</el-button>
                    <el-button v-if="(scope.row.status === 'FAILED' || scope.row.status === 'PARTIAL_FAILED') && auth.hasPermission('message:edit')"
                        link type="primary" @click="resendAll(scope.row)">重发失败</el-button>
                    <el-button v-if="(scope.row.status === 'SENT' || scope.row.status === 'PARTIAL_FAILED') && auth.hasPermission('message:delete')"
                        link type="warning" @click="revokeMsg(scope.row)">撤回</el-button>
                    <el-button v-if="scope.row.status === 'DRAFT' && auth.hasPermission('message:delete')" link type="danger"
                        @click="deleteDraft(scope.row)">删除草稿</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div style="display: flex; justify-content: flex-end; margin-top: 10px;">
            <el-pagination :page-sizes="[15, 30, 50, 100]" layout="total, sizes, prev, pager, next"
                v-model:current-page="currentPage" v-model:page-size="pageSize" :default-page-size="15"
                :total="total" @size-change="loadData" @current-change="loadData" />
        </div>

        <!-- 发送 / 编辑草稿对话框 -->
        <el-dialog v-model="sendDialogVisible" :title="editingDraftId ? '编辑草稿' : '发送消息'" width="820" draggable destroy-on-close>
            <div class="send-dialog-body">
            <el-form :model="sendForm" label-width="90px">
                <el-form-item label="标题">
                    <el-input v-model="sendForm.title" placeholder="请输入消息标题（邮件渠道必填）" maxlength="200" show-word-limit />
                </el-form-item>
                <el-form-item label="正文格式">
                    <el-radio-group v-model="sendForm.contentType">
                        <el-radio value="TEXT">纯文本</el-radio>
                        <el-radio value="HTML" :disabled="!htmlAllowed">HTML（富文本）</el-radio>
                    </el-radio-group>
                    <span v-if="!htmlAllowed" class="form-tip">HTML 富文本仅支持单独选择「电子邮件」渠道时使用</span>
                </el-form-item>
                <el-form-item label="内容">
                    <RichTextEditor v-if="sendForm.contentType === 'HTML'" v-model="sendForm.content"
                        placeholder="请输入邮件正文，支持加粗、列表、链接等格式" />
                    <el-input v-else v-model="sendForm.content" type="textarea" :rows="4"
                        placeholder="使用模板时可留空，由模板渲染" />
                </el-form-item>
                <el-row :gutter="16">
                    <el-col :span="12">
                        <el-form-item label="发送渠道">
                            <el-select v-model="sendForm.channels" multiple placeholder="请选择发送渠道" style="width: 100%"
                                @change="onChannelsChange" collapse-tags collapse-tags-tooltip :max-collapse-tags="3">
                                <el-option v-for="opt in channelOptions" :key="opt.value" :label="channelOptionLabel(opt)"
                                    :value="opt.value" :disabled="opt.enabled === false" />
                            </el-select>
                        </el-form-item>
                    </el-col>
                    <el-col :span="12">
                        <el-form-item label="消息模板">
                            <el-select v-model="sendForm.templateCode" placeholder="不使用模板（自由内容）" clearable filterable
                                style="width: 100%" @change="onTemplateChange">
                                <el-option v-for="t in templateOptions" :key="t.id"
                                    :label="`${t.name} (${t.code} / ${channelLabel(t.channel)})`" :value="t.code"
                                    :disabled="t.status !== 'enabled'" />
                            </el-select>
                        </el-form-item>
                    </el-col>
                </el-row>
                <el-form-item v-if="sendForm.templateCode" label="模板变量">
                    <el-input v-model="sendForm.templateParamsText" type="textarea" :rows="2"
                        placeholder='JSON 对象，如 {"applicant":"张三","contractName":"年度采购合同"}' />
                </el-form-item>
                <el-row :gutter="16">
                    <el-col :span="12">
                        <el-form-item label="弹窗提醒">
                            <el-switch v-model="sendForm.popup" :disabled="!sendForm.channels.includes('inbox')" />
                            <span class="form-tip">仅站内信(inbox)渠道支持弹窗提醒</span>
                        </el-form-item>
                    </el-col>
                    <el-col :span="12">
                        <el-form-item label="过期时间">
                            <el-date-picker v-model="sendForm.expireTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
                                placeholder="可选，晚于当前时间" style="width: 100%" />
                        </el-form-item>
                    </el-col>
                </el-row>
                <el-form-item label="接收目标">
                    <div style="width: 100%;">
                        <el-tabs v-model="targetTab" class="target-tabs">
                            <el-tab-pane label="部门（树形）" name="DEPT">
                                <div class="target-picker">
                                    <el-input v-model="deptKeyword" placeholder="搜索部门名称" clearable size="small" />
                                    <div v-loading="deptTreeLoading" class="target-tree-box">
                                        <el-tree v-if="filteredDeptTree.length" ref="deptTreeRef" :data="filteredDeptTree"
                                            node-key="id" show-checkbox default-expand-all
                                            :expand-on-click-node="false"
                                            :props="{ label: 'deptName', children: 'children' }"
                                            @check="onDeptCheck" />
                                        <el-empty v-else description="暂无匹配部门" :image-size="48" />
                                    </div>
                                    <div class="picker-tip">选择部门后，将向该部门及子部门下的在职人员发送（包含跨部门任职人员）</div>
                                </div>
                            </el-tab-pane>
                            <el-tab-pane label="用户搜索" name="USER">
                                <div class="target-picker">
                                    <el-select v-model="selectedUserIds" multiple filterable remote reserve-keyword
                                        :remote-method="searchUsers" :loading="userLoading" placeholder="输入姓名或工号搜索用户"
                                        style="width: 100%" @change="onUsersChange" collapse-tags collapse-tags-tooltip :max-collapse-tags="3">
                                        <el-option v-for="u in userSelectOptions" :key="u.employeeId" :value="u.employeeId"
                                            :label="`${u.realName}（${u.employeeId}）`">
                                            <div class="picker-option">
                                                <span>{{ u.realName }}（{{ u.employeeId }}）</span>
                                                <span class="picker-option-sub">{{ u.deptName || '' }}</span>
                                            </div>
                                        </el-option>
                                    </el-select>
                                    <div class="picker-tip">支持按姓名/工号模糊搜索，可多选</div>
                                </div>
                            </el-tab-pane>
                            <el-tab-pane label="角色" name="ROLE">
                                <div class="target-picker">
                                    <el-select v-model="selectedRoleIds" multiple filterable remote reserve-keyword
                                        :remote-method="searchRoles" :loading="roleLoading" placeholder="输入角色名称或编码搜索角色"
                                        style="width: 100%" @change="onRolesChange" collapse-tags collapse-tags-tooltip :max-collapse-tags="3">
                                        <el-option v-for="r in roleSelectOptions" :key="r.id" :value="r.id" :label="`${r.roleName}（${r.roleCode}）`" />
                                    </el-select>
                                    <div class="picker-tip">选择角色后，将向该角色绑定的在职人员发送</div>
                                </div>
                            </el-tab-pane>
                        </el-tabs>
                        <div class="selected-targets">
                            <el-tag v-for="(t, idx) in sendForm.targets" :key="t.type + '-' + t.id" closable
                                style="margin-right: 6px; margin-bottom: 6px;" @close="removeTarget(idx)">
                                {{ targetTypeLabel(t.type) }}：{{ t.name || t.id }}
                            </el-tag>
                            <span v-if="sendForm.targets.length === 0" style="color:#909399;font-size:12px;">尚未添加目标</span>
                        </div>
                    </div>
                </el-form-item>
                <el-form-item label="受众预览">
                    <div style="width: 100%;">
                        <el-button :loading="previewing" :disabled="sendForm.targets.length === 0" @click="previewTargets">
                            预览接收人
                        </el-button>
                        <div v-if="previewResult" class="preview-result">
                            <div>去重后接收人数：<b>{{ previewResult.recipientCount }}</b></div>
                            <div v-for="(item, idx) in previewResult.targets" :key="idx"
                                :style="{ color: item.valid ? '#67c23a' : '#f56c6c' }">
                                {{ targetTypeLabel(item.type) }} {{ item.targetName || item.targetId }}
                                <span v-if="item.targetName">（{{ item.targetId }}）</span>
                                ：{{ item.valid ? `有效 ${item.resolvedCount} 人` : item.message }}
                            </div>
                            <div v-if="previewResult.channelPreviews && previewResult.channelPreviews.length"
                                class="preview-channels">
                                <div v-for="cp in previewResult.channelPreviews" :key="cp.channel" class="preview-channel-item">
                                    <el-tag size="small" :type="cp.enabled ? 'success' : 'info'">
                                        {{ cp.name || channelLabel(cp.channel) }}
                                    </el-tag>
                                    <span v-if="!cp.enabled" class="warn-text">
                                        未启用{{ cp.disabledReason ? '：' + cp.disabledReason : '' }}
                                    </span>
                                    <template v-else>
                                        <span>可送达 <b>{{ cp.deliverableCount }}</b> / {{ previewResult.recipientCount }} 人</span>
                                        <span v-if="cp.undeliverableCount > 0" class="warn-text">{{ cp.message }}</span>
                                    </template>
                                </div>
                            </div>
                            <div v-if="previewResult.sample && previewResult.sample.length" style="color:#909399;margin-top:4px;">
                                样例：{{ previewResult.sample.map((s: any) => `${s.realName || ''}(${s.userId})`).join('、') }}
                            </div>
                        </div>
                    </div>
                </el-form-item>
            </el-form>
            </div>
            <template #footer>
                <el-button @click="sendDialogVisible = false">取消</el-button>
                <el-button v-if="auth.hasPermission(editingDraftId ? 'message:edit' : 'message:create')" :loading="savingDraft"
                    @click="saveDraft">保存草稿</el-button>
                <el-button v-if="auth.hasPermission('message:create')" type="primary" :loading="sending" @click="submitSend">
                    提交发送
                </el-button>
            </template>
        </el-dialog>

        <!-- 详情对话框 -->
        <el-dialog v-model="detailDialogVisible" title="消息详情" width="860" destroy-on-close>
            <div v-if="detailData" class="msg-detail">
                <div class="detail-header">
                    <span class="detail-title">{{ detailData.title }}</span>
                    <el-tag :type="statusTagType(detailData.status)" size="small">{{ statusLabel(detailData.status) }}</el-tag>
                </div>
                <div class="detail-meta">
                    <span>发送人：{{ detailData.senderName }}（{{ detailData.senderId }} / {{ detailData.senderType }}）</span>
                    <span>发送时间：{{ detailData.sendTime }}</span>
                    <span>租户：{{ detailData.tenantName || detailData.tenantCode }}</span>
                </div>
                <div class="detail-meta">
                    <span>渠道：
                        <el-tag v-for="ch in detailData.channels" :key="ch" size="small" style="margin-right:4px;">
                            {{ channelLabel(ch) }}{{ detailData.popup && ch === 'inbox' ? '(弹窗)' : '' }}
                        </el-tag>
                    </span>
                    <span>接收人数：{{ detailData.receiverCount }}，已读：{{ detailData.readCount }}</span>
                </div>
                <div v-if="detailData.templateCode" class="detail-meta">
                    <span>模板编码：{{ detailData.templateCode }}</span>
                    <span>过期时间：{{ detailData.expireTime || '-' }}</span>
                </div>
                <div class="detail-section-title">接收目标</div>
                <div style="margin-bottom: 8px;">
                    <el-tag v-for="(t, idx) in detailData.targets" :key="idx" size="small" style="margin-right:6px;">
                        {{ targetTypeLabel(t.typeName) }}: {{ t.targetId }}<span v-if="t.targetName">（{{ t.targetName }}）</span>
                    </el-tag>
                </div>
                <div class="detail-section-title">渠道投递统计</div>
                <el-table :data="detailData.channelStats" size="small" style="margin-bottom: 12px;">
                    <el-table-column label="渠道" width="120">
                        <template #default="scope">{{ channelLabel(scope.row.channel) }}</template>
                    </el-table-column>
                    <el-table-column prop="total" label="总数" width="80" />
                    <el-table-column prop="pending" label="待发送" width="80" />
                    <el-table-column prop="sending" label="发送中" width="80" />
                    <el-table-column prop="success" label="成功" width="80" />
                    <el-table-column prop="failed" label="失败" width="80" />
                </el-table>
                <div class="detail-section-title">
                    正文
                    <el-tag v-if="detailData.contentType === 'HTML'" size="small" type="warning" style="margin-left:6px;">HTML</el-tag>
                </div>
                <div v-if="detailData.contentType === 'HTML'" class="detail-content html-content"
                    v-html="sanitizeHtml(detailData.content)"></div>
                <div v-else class="detail-content">{{ detailData.content }}</div>
            </div>
            <template #footer>
                <el-button @click="detailDialogVisible = false">关闭</el-button>
                <el-button v-if="detailData" @click="showSendLogs(detailData.messageId)">查看发送日志</el-button>
            </template>
        </el-dialog>

        <!-- 发送日志对话框 -->
        <el-dialog v-model="logDialogVisible" title="发送日志" width="980" destroy-on-close>
            <el-table :data="logData" stripe style="width: 100%" max-height="520">
                <el-table-column label="接收人" width="160">
                    <template #default="scope">
                        {{ scope.row.userName || '' }} <span style="color:#909399">{{ scope.row.userId }}</span>
                    </template>
                </el-table-column>
                <el-table-column label="渠道" width="110">
                    <template #default="scope">{{ channelLabel(scope.row.channel) }}</template>
                </el-table-column>
                <el-table-column label="状态" width="100">
                    <template #default="scope">
                        <el-tag :type="deliveryStatusTagType(scope.row.status)" size="small">
                            {{ deliveryStatusLabel(scope.row.status) }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column prop="provider" label="供应商" width="110" />
                <el-table-column prop="errorMsg" label="错误信息" show-overflow-tooltip min-width="180" />
                <el-table-column label="重试" width="80">
                    <template #default="scope">{{ scope.row.retryCount }} / {{ scope.row.maxRetry }}</template>
                </el-table-column>
                <el-table-column label="最近尝试" width="165">
                    <template #default="scope">{{ scope.row.lastAttemptTime || scope.row.sendTime }}</template>
                </el-table-column>
                <el-table-column label="操作" width="90">
                    <template #default="scope">
                        <el-button v-if="scope.row.status === 'failed' && auth.hasPermission('message:edit')" link type="primary"
                            @click="resendOne(scope.row)">重发</el-button>
                    </template>
                </el-table-column>
            </el-table>
            <template #footer>
                <el-button @click="logDialogVisible = false">关闭</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, nextTick, onActivated, onMounted } from 'vue'
import { Search, Refresh, Promotion } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import DOMPurify from 'dompurify'
import http from '@/js/httpProxy.js'
import auth from '@/js/auth.js'
import RichTextEditor from './components/RichTextEditor.vue'

interface MessageManageVO {
    messageId: string
    title: string
    content: string
    senderId: string
    senderName: string
    senderType: string
    status: string
    popup: boolean
    templateCode: string
    sendTime: string
    expireTime?: string
    createTime: string
    receiverCount: number
    readCount: number
    channels: string[]
    tenantCode: string
    tenantName?: string
}

interface MessageSendLog {
    id: string
    messageId: string
    receiverId: string
    userId: string
    userName?: string
    channel: string
    status: string
    provider?: string
    providerMessageId?: string
    errorMsg?: string
    retryCount: number
    maxRetry: number
    sendTime: string
    lastAttemptTime?: string
    nextRetryTime?: string
}

interface TargetItem {
    type: string
    id: string
    name?: string
}

interface ChannelOption {
    value: string
    label: string
    enabled?: boolean
    disabledReason?: string
    supportsHtml?: boolean
    supportsTitle?: boolean
}

interface TargetUserOption {
    employeeId: string
    realName: string
    deptId?: string
    deptName?: string
}

interface TargetRoleOption {
    id: string
    roleCode: string
    roleName: string
}

const defaultChannelOptions: ChannelOption[] = [
    { value: 'inbox', label: '站内信', enabled: true },
    { value: 'sms', label: '手机短信', enabled: true },
    { value: 'email', label: '电子邮件', enabled: true },
    { value: 'wxwork', label: '企业微信', enabled: true },
    { value: 'dingtalk', label: '钉钉', enabled: true }
]
const channelCatalog = ref<ChannelOption[]>([])
const channelOptions = computed<ChannelOption[]>(() =>
    channelCatalog.value.length ? channelCatalog.value : defaultChannelOptions
)

const statusOptions = [
    { value: 'DRAFT', label: '草稿' },
    { value: 'QUEUED', label: '发送中' },
    { value: 'SENT', label: '已发送' },
    { value: 'PARTIAL_FAILED', label: '部分失败' },
    { value: 'FAILED', label: '失败' },
    { value: 'REVOKED', label: '已撤回' }
]

const tableData = ref<MessageManageVO[]>([])
const queryParam = ref({
    title: '',
    senderName: '',
    status: '',
    createTimeBegin: '',
    createTimeEnd: ''
})
const currentPage = ref(1)
const pageSize = ref(15)
const total = ref(0)

const sendDialogVisible = ref(false)
const editingDraftId = ref('')
const savingDraft = ref(false)
const sending = ref(false)
const previewing = ref(false)
const templateOptions = ref<any[]>([])
const previewResult = ref<any>(null)

const defaultSendForm = () => ({
    title: '',
    content: '',
    contentType: 'TEXT',
    channels: ['inbox'] as string[],
    popup: false,
    templateCode: '',
    templateParamsText: '',
    expireTime: '',
    targets: [] as TargetItem[],
    requestId: ''
})
const sendForm = ref(defaultSendForm())

const htmlAllowed = computed(() => isHtmlAllowed(sendForm.value.channels))

// ==================== 目标选择器状态 ====================
const targetTab = ref('DEPT')
const deptTree = ref<any[]>([])
const deptTreeLoading = ref(false)
const deptKeyword = ref('')
const deptTreeRef = ref<any>(null)

const userOptions = ref<TargetUserOption[]>([])
const userCache = ref<Record<string, TargetUserOption>>({})
const selectedUserIds = ref<string[]>([])
const userLoading = ref(false)
let userSearchSeq = 0

const roleOptions = ref<TargetRoleOption[]>([])
const roleCache = ref<Record<string, TargetRoleOption>>({})
const selectedRoleIds = ref<string[]>([])
const roleLoading = ref(false)
let roleSearchSeq = 0

const deptNodeMap = computed<Record<string, any>>(() => {
    const map: Record<string, any> = {}
    const walk = (nodes: any[]) => {
        for (const node of nodes || []) {
            map[node.id] = node
            if (node.children && node.children.length) walk(node.children)
        }
    }
    walk(deptTree.value)
    return map
})

const deptParentMap = computed<Record<string, string>>(() => {
    const map: Record<string, string> = {}
    const walk = (nodes: any[], parentId?: string) => {
        for (const node of nodes || []) {
            if (parentId !== undefined) map[String(node.id)] = parentId
            if (node.children && node.children.length) walk(node.children, String(node.id))
        }
    }
    walk(deptTree.value)
    return map
})

const filteredDeptTree = computed(() => {
    const keyword = deptKeyword.value.trim().toLowerCase()
    const filter = (nodes: any[]): any[] => {
        const result: any[] = []
        for (const node of nodes || []) {
            const children = filter(node.children || [])
            if (!keyword || (node.deptName || '').toLowerCase().includes(keyword) || children.length > 0) {
                result.push({ ...node, children })
            }
        }
        return result
    }
    return filter(deptTree.value)
})

const userSelectOptions = computed<TargetUserOption[]>(() => {
    const map = new Map<string, TargetUserOption>()
    for (const u of userOptions.value) map.set(u.employeeId, u)
    for (const id of selectedUserIds.value) {
        const cached = userCache.value[id]
        if (cached && !map.has(id)) map.set(id, cached)
    }
    return [...map.values()]
})

const roleSelectOptions = computed<TargetRoleOption[]>(() => {
    const map = new Map<string, TargetRoleOption>()
    for (const r of roleOptions.value) map.set(r.id, r)
    for (const id of selectedRoleIds.value) {
        const cached = roleCache.value[id]
        if (cached && !map.has(id)) map.set(id, cached)
    }
    return [...map.values()]
})

const detailDialogVisible = ref(false)
const detailData = ref<any>(null)

const logDialogVisible = ref(false)
const logData = ref<MessageSendLog[]>([])

let mountedOnce = false
onMounted(() => {
    mountedOnce = true
    loadChannelCatalog()
    loadData()
})
onActivated(() => {
    if (!mountedOnce) {
        loadData()
    }
    mountedOnce = false
})

function channelOptionLabel(opt: ChannelOption): string {
    return opt.enabled === false ? `${opt.label}（未启用）` : opt.label
}

function channelLabel(code: string): string {
    if (code === 'inner' || code === 'inner_pop') return '站内信'
    return channelOptions.value.find(c => c.value === code)?.label || code
}

function targetTypeLabel(type: string): string {
    if (type === 'USER') return '用户'
    if (type === 'DEPT') return '部门'
    if (type === 'ROLE') return '角色'
    return type || ''
}

function sanitizeHtml(html: string): string {
    return DOMPurify.sanitize(html || '')
}

function statusLabel(code: string): string {
    return statusOptions.find(s => s.value === code)?.label || code
}

function statusTagType(code: string): 'info' | 'success' | 'danger' | 'warning' {
    if (code === 'SENT') return 'success'
    if (code === 'PARTIAL_FAILED') return 'warning'
    if (code === 'FAILED') return 'danger'
    if (code === 'REVOKED') return 'info'
    return 'info'
}

function deliveryStatusLabel(code: string): string {
    if (code === 'success') return '成功'
    if (code === 'failed') return '失败'
    if (code === 'pending') return '待发送'
    if (code === 'sending') return '发送中'
    return code
}

function deliveryStatusTagType(code: string): 'success' | 'danger' | 'warning' | 'info' {
    if (code === 'success') return 'success'
    if (code === 'failed') return 'danger'
    if (code === 'pending' || code === 'sending') return 'warning'
    return 'info'
}

function onSearch() {
    currentPage.value = 1
    loadData()
}

function loadData() {
    const params: Record<string, any> = {
        current: currentPage.value,
        size: pageSize.value
    }
    if (queryParam.value.title) params.title = queryParam.value.title
    if (queryParam.value.senderName) params.senderName = queryParam.value.senderName
    if (queryParam.value.status) params.status = queryParam.value.status
    if (queryParam.value.createTimeBegin) params.createTimeBegin = queryParam.value.createTimeBegin
    if (queryParam.value.createTimeEnd) params.createTimeEnd = queryParam.value.createTimeEnd
    http.get('/message/manage/list', { params }).then(({ data }) => {
        if (data.code === 200) {
            tableData.value = data.data?.data || []
            total.value = data.data?.total || 0
        } else {
            ElMessage.error(data.msg || '查询失败')
        }
    })
}

function genRequestId(): string {
    return 'ui-' + Date.now() + '-' + Math.random().toString(36).slice(2, 8)
}

function loadTemplates() {
    http.get('/message/template/list', { params: { current: 1, size: 200 } }).then(({ data }) => {
        if (data.code === 200) {
            templateOptions.value = data.data?.data || []
        }
    })
}

function loadChannelCatalog() {
    http.get('/message/manage/channels').then(({ data }) => {
        if (data.code === 200 && Array.isArray(data.data) && data.data.length) {
            channelCatalog.value = data.data.map((c: any) => ({
                value: c.channel,
                label: c.name,
                enabled: c.enabled,
                disabledReason: c.disabledReason,
                supportsHtml: c.supportsHtml,
                supportsTitle: c.supportsTitle
            }))
        }
    }).catch(() => {})
}

// ==================== 目标选择器 ====================
function loadDeptTree() {
    deptTreeLoading.value = true
    http.get('/message/manage/target/depts').then(({ data }) => {
        if (data.code === 200) {
            deptTree.value = data.data || []
        } else {
            ElMessage.error(data.msg || '加载部门树失败')
        }
    }).finally(() => {
        deptTreeLoading.value = false
    })
}

function searchUsers(keyword: string) {
    const seq = ++userSearchSeq
    userLoading.value = true
    http.get('/message/manage/target/users', { params: { keyword: keyword || '' } }).then(({ data }) => {
        if (seq !== userSearchSeq) return
        if (data.code === 200) {
            const list: TargetUserOption[] = data.data || []
            userOptions.value = list
            for (const item of list) {
                userCache.value[item.employeeId] = item
            }
        }
    }).finally(() => {
        if (seq === userSearchSeq) userLoading.value = false
    })
}

function searchRoles(keyword: string) {
    const seq = ++roleSearchSeq
    roleLoading.value = true
    http.get('/message/manage/target/roles', { params: { keyword: keyword || '' } }).then(({ data }) => {
        if (seq !== roleSearchSeq) return
        if (data.code === 200) {
            const list: TargetRoleOption[] = data.data || []
            roleOptions.value = list
            for (const item of list) {
                roleCache.value[item.id] = item
            }
        }
    }).finally(() => {
        if (seq === roleSearchSeq) roleLoading.value = false
    })
}

function getCheckedDeptIds(): string[] {
    const keys = deptTreeRef.value?.getCheckedKeys() || []
    return keys.map((key: any) => String(key))
}

function syncDeptCheckedFromTargets() {
    if (!deptTreeRef.value) return
    const deptIds = sendForm.value.targets.filter(t => t.type === 'DEPT').map(t => t.id)
    deptTreeRef.value.setCheckedKeys(deptIds)
}

function onDeptCheck() {
    const checkedIds = getCheckedDeptIds()
    const checkedSet = new Set(checkedIds)
    // 级联勾选时仅保留最上层被完全选中的部门，避免父子部门重复添加
    const targetIds = checkedIds.filter(id => {
        let parentId = deptParentMap.value[id]
        while (parentId) {
            if (checkedSet.has(parentId)) return false
            parentId = deptParentMap.value[parentId]
        }
        return true
    })
    const targetSet = new Set(targetIds)
    for (let i = sendForm.value.targets.length - 1; i >= 0; i--) {
        const t = sendForm.value.targets[i]
        if (t.type === 'DEPT' && !targetSet.has(t.id)) {
            sendForm.value.targets.splice(i, 1)
        }
    }
    for (const id of targetIds) {
        if (!sendForm.value.targets.some(t => t.type === 'DEPT' && t.id === id)) {
            sendForm.value.targets.push({ type: 'DEPT', id, name: deptNodeMap.value[id]?.deptName || '' })
        }
    }
    previewResult.value = null
}

function onUsersChange(ids: string[]) {
    const selectedSet = new Set(ids || [])
    for (let i = sendForm.value.targets.length - 1; i >= 0; i--) {
        const t = sendForm.value.targets[i]
        if (t.type === 'USER' && !selectedSet.has(t.id)) {
            sendForm.value.targets.splice(i, 1)
        }
    }
    for (const id of selectedSet) {
        if (!sendForm.value.targets.some(t => t.type === 'USER' && t.id === id)) {
            sendForm.value.targets.push({
                type: 'USER',
                id,
                name: userCache.value[id]?.realName || ''
            })
        }
    }
    previewResult.value = null
}

function onRolesChange(ids: string[]) {
    const selectedSet = new Set(ids || [])
    for (let i = sendForm.value.targets.length - 1; i >= 0; i--) {
        const t = sendForm.value.targets[i]
        if (t.type === 'ROLE' && !selectedSet.has(t.id)) {
            sendForm.value.targets.splice(i, 1)
        }
    }
    for (const id of selectedSet) {
        if (!sendForm.value.targets.some(t => t.type === 'ROLE' && t.id === id)) {
            sendForm.value.targets.push({
                type: 'ROLE',
                id,
                name: roleCache.value[id]?.roleName || ''
            })
        }
    }
    previewResult.value = null
}

function removeTarget(index: number) {
    const target = sendForm.value.targets[index]
    sendForm.value.targets.splice(index, 1)
    if (!target) return
    if (target.type === 'USER') {
        selectedUserIds.value = selectedUserIds.value.filter(id => id !== target.id)
    } else if (target.type === 'ROLE') {
        selectedRoleIds.value = selectedRoleIds.value.filter(id => id !== target.id)
    } else if (target.type === 'DEPT') {
        nextTick(() => syncDeptCheckedFromTargets())
    }
    previewResult.value = null
}

watch(filteredDeptTree, async () => {
    await nextTick()
    syncDeptCheckedFromTargets()
})

watch(sendDialogVisible, async (visible) => {
    if (visible) {
        await nextTick()
        syncDeptCheckedFromTargets()
    }
})

function initTargetPicker() {
    selectedUserIds.value = sendForm.value.targets.filter(t => t.type === 'USER').map(t => t.id)
    selectedRoleIds.value = sendForm.value.targets.filter(t => t.type === 'ROLE').map(t => t.id)
    for (const target of sendForm.value.targets) {
        if (target.type === 'USER' && target.name && !userCache.value[target.id]) {
            userCache.value[target.id] = { employeeId: target.id, realName: target.name }
        }
        if (target.type === 'ROLE' && target.name && !roleCache.value[target.id]) {
            roleCache.value[target.id] = { id: target.id, roleCode: '', roleName: target.name }
        }
    }
    nextTick(() => syncDeptCheckedFromTargets())
}

function openSendDialog(messageId?: string) {
    previewResult.value = null
    targetTab.value = 'DEPT'
    deptKeyword.value = ''
    selectedUserIds.value = []
    selectedRoleIds.value = []
    userOptions.value = []
    roleOptions.value = []
    userCache.value = {}
    roleCache.value = {}
    loadChannelCatalog()
    loadDeptTree()
    searchUsers('')
    searchRoles('')
    if (templateOptions.value.length === 0) {
        loadTemplates()
    }
    if (!messageId) {
        editingDraftId.value = ''
        sendForm.value = defaultSendForm()
        sendForm.value.requestId = genRequestId()
        sendDialogVisible.value = true
        initTargetPicker()
        return
    }
    http.get('/message/manage/detail', { params: { messageId } }).then(({ data }) => {
        if (data.code !== 200) {
            ElMessage.error(data.msg || '加载草稿失败')
            return
        }
        const detail = data.data
        editingDraftId.value = messageId
        sendForm.value = {
            title: detail.title || '',
            content: detail.content || '',
            contentType: detail.contentType || 'TEXT',
            channels: detail.channels || ['inbox'],
            popup: !!detail.popup,
            templateCode: detail.templateCode || '',
            templateParamsText: '',
            expireTime: detail.expireTime || '',
            targets: (detail.targets || []).map((t: any) => ({
                type: t.typeName || (t.targetType === 1 ? 'USER' : t.targetType === 2 ? 'DEPT' : 'ROLE'),
                id: t.targetId,
                name: t.targetName || ''
            })),
            requestId: genRequestId()
        }
        sendDialogVisible.value = true
        initTargetPicker()
    })
}

function isHtmlAllowed(channels: string[]): boolean {
    return channels.length === 1 && channels[0] === 'email'
}

function onChannelsChange(val: string[]) {
    if (!val.includes('inbox')) {
        sendForm.value.popup = false
    }
    if (sendForm.value.contentType === 'HTML' && !isHtmlAllowed(val)) {
        sendForm.value.contentType = 'TEXT'
    }
}

function onTemplateChange() {
    sendForm.value.templateParamsText = ''
}

function buildPayload() {
    let templateParams: Record<string, string> | undefined = undefined
    if (sendForm.value.templateCode && sendForm.value.templateParamsText.trim()) {
        try {
            templateParams = JSON.parse(sendForm.value.templateParamsText)
        } catch (e) {
            throw new Error('模板变量必须是合法 JSON 对象')
        }
    }
    const channels = [...sendForm.value.channels]
    return {
        requestId: sendForm.value.requestId,
        title: sendForm.value.title,
        content: sendForm.value.content,
        contentType: sendForm.value.contentType,
        channels,
        popup: channels.includes('inbox') ? sendForm.value.popup : false,
        templateCode: sendForm.value.templateCode || undefined,
        templateParams,
        expireTime: sendForm.value.expireTime || undefined,
        targets: sendForm.value.targets.map(t => ({ type: t.type, id: t.id }))
    }
}

function validateBeforeSubmit(): boolean {
    if (sendForm.value.channels.length === 0) {
        ElMessage.warning('请选择发送渠道')
        return false
    }
    if (!sendForm.value.templateCode && !sendForm.value.content) {
        ElMessage.warning('请输入内容或选择模板')
        return false
    }
    if (sendForm.value.targets.length === 0) {
        ElMessage.warning('请添加接收目标')
        return false
    }
    return true
}

function previewTargets() {
    previewing.value = true
    http.post('/message/manage/preview', {
        targets: sendForm.value.targets.map(t => ({ type: t.type, id: t.id })),
        channels: sendForm.value.channels
    }).then(({ data }) => {
        if (data.code === 200) {
            previewResult.value = data.data
        } else {
            ElMessage.error(data.msg || '预览失败')
        }
    }).finally(() => {
        previewing.value = false
    })
}

function saveDraft() {
    if (!validateBeforeSubmit()) return
    let payload: any
    try {
        payload = buildPayload()
    } catch (e: any) {
        ElMessage.warning(e.message)
        return
    }
    savingDraft.value = true
    const request = editingDraftId.value
        ? http.post('/message/manage/draft/update', payload, { params: { messageId: editingDraftId.value } })
        : http.post('/message/manage/save', payload)
    request.then(({ data }) => {
        if (data.code === 200) {
            ElMessage.success(editingDraftId.value ? '草稿已更新' : '草稿已保存')
            sendDialogVisible.value = false
            loadData()
        } else {
            ElMessage.error(data.msg || '保存失败')
        }
    }).finally(() => {
        savingDraft.value = false
    })
}

function submitSend() {
    if (!validateBeforeSubmit()) return
    let payload: any
    try {
        payload = buildPayload()
    } catch (e: any) {
        ElMessage.warning(e.message)
        return
    }
    sending.value = true
    const request = editingDraftId.value
        ? http.post('/message/manage/send', { requestId: sendForm.value.requestId }, { params: { messageId: editingDraftId.value } })
        : http.post('/message/manage/send', payload)
    request.then(({ data }) => {
        if (data.code === 200) {
            const res = data.data || {}
            ElMessage.success(`已受理，接收人数：${res.recipientCount ?? 0}`)
            sendDialogVisible.value = false
            loadData()
        } else {
            ElMessage.error(data.msg || '发送失败')
        }
    }).finally(() => {
        sending.value = false
    })
}

function showDetail(messageId: string) {
    http.get('/message/manage/detail', { params: { messageId } }).then(({ data }) => {
        if (data.code === 200) {
            detailData.value = data.data
            detailDialogVisible.value = true
        } else {
            ElMessage.error(data.msg || '查询失败')
        }
    })
}

function showSendLogs(messageId: string) {
    http.get('/message/manage/sendLog', { params: { messageId } }).then(({ data }) => {
        if (data.code === 200) {
            logData.value = data.data || []
            logDialogVisible.value = true
        } else {
            ElMessage.error(data.msg || '查询失败')
        }
    })
}

function resendAll(row: MessageManageVO) {
    ElMessageBox.confirm('确认重发该消息的全部失败渠道？', '重发确认', { type: 'warning' }).then(() => {
        const form = new FormData()
        form.append('messageId', row.messageId)
        http.post('/message/manage/resend', form).then(({ data }) => {
            if (data.code === 200) {
                ElMessage.success(`已重置 ${data.data ?? 0} 条失败任务，等待重新投递`)
                loadData()
            } else {
                ElMessage.error(data.msg || '重发失败')
            }
        })
    }).catch(() => {})
}

function resendOne(log: MessageSendLog) {
    const form = new FormData()
    form.append('messageId', log.messageId)
    form.append('receiverId', log.receiverId)
    form.append('channel', log.channel)
    http.post('/message/manage/resend', form).then(({ data }) => {
        if (data.code === 200) {
            ElMessage.success('已重置投递任务，等待重新投递')
            showSendLogs(log.messageId)
            loadData()
        } else {
            ElMessage.error(data.msg || '重发失败')
        }
    })
}

function revokeMsg(row: MessageManageVO) {
    ElMessageBox.confirm(
        '撤回仅会从站内收件箱隐藏该消息，无法召回已发出的短信、邮件、企业微信和钉钉消息。确认撤回？',
        '撤回确认',
        { type: 'warning' }
    ).then(() => {
        const form = new FormData()
        form.append('messageId', row.messageId)
        http.post('/message/manage/revoke', form).then(({ data }) => {
            if (data.code === 200) {
                ElMessage.success('已撤回站内展示')
                loadData()
            } else {
                ElMessage.error(data.msg || '撤回失败')
            }
        })
    }).catch(() => {})
}

function deleteDraft(row: MessageManageVO) {
    ElMessageBox.confirm('确认删除该草稿？', '删除确认', { type: 'warning' }).then(() => {
        const form = new FormData()
        form.append('messageId', row.messageId)
        http.post('/message/manage/delete', form).then(({ data }) => {
            if (data.code === 200) {
                ElMessage.success('草稿已删除')
                loadData()
            } else {
                ElMessage.error(data.msg || '删除失败')
            }
        })
    }).catch(() => {})
}
</script>

<style lang="css" scoped>
.detail-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-weight: bold;
    font-size: 16px;
    margin-bottom: 10px;
}
.detail-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 16px;
    color: #606266;
    font-size: 13px;
    margin-bottom: 8px;
}
.detail-section-title {
    font-weight: 600;
    margin: 12px 0 6px;
    font-size: 13px;
}
.detail-content {
    max-height: 240px;
    overflow-y: auto;
    white-space: pre-wrap;
    word-break: break-all;
    line-height: 1.7;
    padding: 10px;
    background: #f5f7fa;
    border-radius: 4px;
}
.detail-content.html-content {
    white-space: normal;
}
.html-content :deep(p) {
    margin: 0 0 6px;
}
.html-content :deep(ul),
.html-content :deep(ol) {
    margin: 4px 0 8px;
    padding-left: 22px;
}
.html-content :deep(a) {
    color: #409eff;
}
.send-dialog-body {
    max-height: 65vh;
    overflow-y: auto;
    padding-right: 8px;
}
.form-tip {
    margin-left: 10px;
    color: #909399;
    font-size: 12px;
    line-height: 1.5;
}
.target-tabs :deep(.el-tabs__header) {
    margin-bottom: 8px;
}
.target-picker {
    display: flex;
    flex-direction: column;
    gap: 6px;
    width: 100%;
}
.target-tree-box {
    max-height: 220px;
    overflow-y: auto;
    border: 1px solid #ebeef5;
    border-radius: 4px;
    padding: 4px;
    min-height: 96px;
}
.picker-tip {
    color: #909399;
    font-size: 12px;
    line-height: 1.5;
}
.picker-option {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
}
.picker-option-sub {
    color: #909399;
    font-size: 12px;
}
.selected-targets {
    margin-top: 10px;
    padding-top: 8px;
    padding-right: 4px;
    border-top: 1px dashed #ebeef5;
    max-height: 104px;
    overflow-y: auto;
}
.preview-result {
    margin-top: 8px;
    padding-right: 4px;
    font-size: 13px;
    line-height: 1.6;
    max-height: 200px;
    overflow-y: auto;
}
.preview-channels {
    margin-top: 6px;
    display: flex;
    flex-direction: column;
    gap: 4px;
}
.preview-channel-item {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
}
.warn-text {
    color: #e6a23c;
}
</style>
