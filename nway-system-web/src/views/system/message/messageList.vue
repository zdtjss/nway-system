<template>
    <div style="width: 98%;margin: 10px auto;">
        <div style="margin-bottom: 10px; display: flex; align-items: center; gap: 8px;">
            <el-button :icon="Refresh" @click="loadData">刷新</el-button>
            <el-button :icon="Check" @click="readAll">全部已读</el-button>
            <el-select v-model="queryParam.isRead" placeholder="已读状态" clearable style="width: 130px" @change="onFilterChange">
                <el-option label="未读" :value="false" />
                <el-option label="已读" :value="true" />
            </el-select>
            <el-input v-model="queryParam.title" placeholder="标题" clearable style="width: 180px" @keyup.enter="onFilterChange" />
            <el-input v-model="queryParam.content" placeholder="内容" clearable style="width: 180px" @keyup.enter="onFilterChange" />
            <el-button :icon="Search" @click="onFilterChange">查询</el-button>
        </div>
        <el-table :data="tableData" stripe style="width: 100%">
            <el-table-column label="标题" width="260">
                <template #default="scope">
                    <el-button link @click="showMsgDetails(scope.row)">{{ scope.row.title }}</el-button>
                    <el-tag v-if="scope.row.popup" size="small" type="warning" style="margin-left:4px;">弹窗</el-tag>
                </template>
            </el-table-column>
            <el-table-column label="发件人" width="180">
                <template #default="scope">
                    <span>{{ scope.row.senderName }} &nbsp;&nbsp;{{ scope.row.senderId }}</span>
                </template>
            </el-table-column>
            <el-table-column prop="content" label="内容" show-overflow-tooltip />
            <el-table-column prop="receiveTime" label="接收时间" width="180" />
            <el-table-column label="渠道" width="260">
                <template #default="scope">
                    <el-tag v-for="ch in scope.row.channels" :key="ch" size="small" style="margin-right: 4px;"
                        :type="channelStatusType(scope.row, ch)">
                        {{ channelLabel(ch) }}{{ channelStatusText(scope.row, ch) }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column prop="isRead" label="是否已读" width="100">
                <template #default="scope">
                    <span>{{ scope.row.isRead ? '已读' : '未读' }}</span>
                </template>
            </el-table-column>
            <el-table-column label="操作" width="200">
                <template #default="scope">
                    <el-button link @click="showMsgDetails(scope.row)">查看</el-button>
                    <el-button v-if="!scope.row.isRead" link @click="msgRead(scope.row.receiverId)">标记已读</el-button>
                    <el-button v-if="hasFailedChannel(scope.row)" link type="danger" @click="resendFailed(scope.row)">
                        重发失败渠道
                    </el-button>
                </template>
            </el-table-column>
        </el-table>
        <div style="display: flex; justify-content: flex-end; margin-top: 10px;">
            <el-pagination :page-sizes="[15, 30, 50, 100]" layout="total, sizes, prev, pager, next"
                v-model:current-page="currentPage" v-model:page-size="pageSize" :default-page-size="15"
                :total="total" @size-change="loadData" @current-change="loadData" />
        </div>

        <el-dialog v-model="msgDetailsVisible" title="消息详情" width="750">
            <div class="msg-detail">
                <div class="msg-detail-header">
                    <span class="msg-title">{{ currentMsg.title }}</span>
                    <el-tag size="small" :type="currentMsg.isRead ? 'info' : 'danger'">
                        {{ currentMsg.isRead ? '已读' : '未读' }}
                    </el-tag>
                </div>
                <div class="msg-detail-meta">
                    <span>{{ currentMsg.senderName }}&nbsp;&nbsp;{{ currentMsg.senderId }}</span>
                    <span>{{ currentMsg.receiveTime }}</span>
                </div>
                <div class="msg-detail-channels">
                    <el-tag v-for="ch in currentMsg.channels" :key="ch" size="small" style="margin-right: 4px;"
                        :type="channelStatusType(currentMsg, ch)">
                        {{ channelLabel(ch) }}{{ channelStatusText(currentMsg, ch) }}
                    </el-tag>
                </div>
                <div class="msg-detail-content">{{ currentMsg.content }}</div>
            </div>
            <template #footer>
                <div class="dialog-footer">
                    <el-button @click="msgDetailsVisible = false">关闭</el-button>
                </div>
            </template>
        </el-dialog>
    </div>
</template>

<script setup lang="ts">
import { ref, onActivated, onDeactivated, onMounted, onUnmounted } from 'vue'
import { Refresh, Search, Check } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import http from '@/js/httpProxy.js'

interface MessageVO {
    id: string
    receiverId: string
    title: string
    senderId: string
    senderName: string
    content: string
    contentType: string
    popup: boolean
    createTime: string
    receiveTime: string
    isRead: boolean
    readTime?: string
    channels: string[]
    channelStatus: Record<string, string>
}

const channelOptions = [
    { value: 'inbox', label: '站内信' },
    { value: 'sms', label: '手机短信' },
    { value: 'email', label: '电子邮件' },
    { value: 'wxwork', label: '企业微信' },
    { value: 'dingtalk', label: '钉钉' }
]

const tableData = ref<MessageVO[]>([])
const msgDetailsVisible = ref(false)
const currentMsg = ref<Partial<MessageVO>>({})
let pollingTimer: ReturnType<typeof setInterval> | null = null

const queryParam = ref<{ isRead: boolean | undefined; title: string; content: string }>({
    isRead: undefined,
    title: '',
    content: ''
})
const currentPage = ref(1)
const pageSize = ref(15)
const total = ref(0)

// KeepAlive include 机制下，异步组件首次渲染（未加载完成）无法匹配组件名而不走缓存，onActivated 不触发；
// 用 onMounted/onUnmounted 兜底保证任何渲染路径都执行加载/清理。
// 缓存路径下挂载时 onMounted 与 onActivated 连触发，用 mountedOnce 标志去重。
let mountedOnce = false
onMounted(() => {
    mountedOnce = true
    startPolling()
})
onActivated(() => {
    if (!mountedOnce) {
        startPolling()
    }
    mountedOnce = false
})

let unmountedOnce = false
onUnmounted(() => {
    unmountedOnce = true
    stopPolling()
})
onDeactivated(() => {
    if (!unmountedOnce) {
        stopPolling()
    }
    unmountedOnce = false
})

function startPolling() {
    loadData()
    if (!pollingTimer) {
        pollingTimer = setInterval(loadData, 60 * 1000)
    }
}

function stopPolling() {
    if (pollingTimer) {
        clearInterval(pollingTimer)
        pollingTimer = null
    }
}

function channelLabel(code: string): string {
    if (code === 'inner' || code === 'inner_pop') return '站内信'
    return channelOptions.find(c => c.value === code)?.label || code
}

function channelStatusType(row: Partial<MessageVO>, ch: string): 'success' | 'danger' | 'warning' | 'info' {
    const st = row.channelStatus?.[ch]
    if (st === 'success') return 'success'
    if (st === 'failed') return 'danger'
    if (st === 'pending' || st === 'sending') return 'warning'
    return 'info'
}

function channelStatusText(row: Partial<MessageVO>, ch: string): string {
    const st = row.channelStatus?.[ch]
    if (st === 'success') return '(成功)'
    if (st === 'failed') return '(失败)'
    if (st === 'pending') return '(待发送)'
    if (st === 'sending') return '(发送中)'
    return '(未知)'
}

function failedChannels(row: Partial<MessageVO>): string[] {
    return (row.channels || []).filter(ch => row.channelStatus?.[ch] === 'failed')
}

function hasFailedChannel(row: Partial<MessageVO>): boolean {
    return failedChannels(row).length > 0
}

async function resendFailed(row: MessageVO) {
    const failed = failedChannels(row)
    if (failed.length === 0) return
    let ok = 0
    for (const ch of failed) {
        try {
            // 后端 @RequestParam，必须使用表单参数（修复原先 JSON body 导致 400 的问题）
            const form = new FormData()
            form.append('messageId', row.id)
            form.append('receiverId', row.receiverId)
            form.append('channel', ch)
            const { data } = await http.post('/message/resend', form)
            if (data.code === 200) {
                ok++
            } else {
                ElMessage.error(data.msg || '重发失败')
            }
        } catch (e) {
            // 错误提示已由 http 拦截器统一处理
        }
    }
    if (ok > 0) {
        ElMessage.success(`已重发 ${ok} 个失败渠道`)
        loadData()
    }
}

function showMsgDetails(msg: MessageVO) {
    currentMsg.value = msg
    msgDetailsVisible.value = true
}

function onFilterChange() {
    currentPage.value = 1
    loadData()
}

function loadData() {
    const params: Record<string, any> = {
        current: currentPage.value,
        size: pageSize.value
    }
    if (queryParam.value.isRead !== undefined && queryParam.value.isRead !== null) {
        params.isRead = queryParam.value.isRead
    }
    if (queryParam.value.title) params.title = queryParam.value.title
    if (queryParam.value.content) params.content = queryParam.value.content
    http.get('/message/list', { params }).then(({ data }) => {
        if (data.code === 200) {
            tableData.value = data.data?.data || []
            total.value = data.data?.total || 0
        }
    })
}

function msgRead(receiveId: string) {
    const formData = new FormData()
    formData.append('receiveId', receiveId)
    http.post('/message/read', formData).then(({ data }) => {
        if (data.code === 200) {
            loadData()
        } else {
            ElMessage.error(data.msg || '操作失败')
        }
    })
}

function readAll() {
    http.post('/message/readAll').then(({ data }) => {
        if (data.code === 200) {
            ElMessage.success('已全部标记为已读')
            loadData()
        } else {
            ElMessage.error(data.msg || '操作失败')
        }
    })
}
</script>

<style lang="css" scoped>
.dialog-footer {
    bottom: 15px;
    right: 20px;
    position: absolute;
}

.msg-detail-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-weight: bold;
    font-size: 16px;
    margin-bottom: 10px;
}

.msg-detail-meta {
    display: flex;
    justify-content: space-between;
    color: #909399;
    font-size: 13px;
    margin-bottom: 10px;
}

.msg-detail-channels {
    margin-bottom: 10px;
}

.msg-detail-content {
    max-height: 260px;
    overflow-y: auto;
    white-space: pre-wrap;
    word-break: break-all;
    line-height: 1.7;
    padding: 10px;
    background: #f5f7fa;
    border-radius: 4px;
}
</style>
