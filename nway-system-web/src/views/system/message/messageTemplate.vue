<template>
    <div style="width: 98%;margin: 10px auto;">
        <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap;">
            <el-input v-model="queryParam.code" placeholder="模板编码" clearable style="width: 160px" @keyup.enter="onSearch" />
            <el-input v-model="queryParam.name" placeholder="模板名称" clearable style="width: 160px" @keyup.enter="onSearch" />
            <el-select v-model="queryParam.channel" placeholder="渠道" clearable style="width: 130px" @change="onSearch">
                <el-option v-for="opt in channelOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
            <el-select v-model="queryParam.status" placeholder="状态" clearable style="width: 120px" @change="onSearch">
                <el-option label="启用" value="enabled" />
                <el-option label="停用" value="disabled" />
            </el-select>
            <el-button :icon="Search" @click="onSearch">查询</el-button>
            <el-button v-if="auth.hasPermission('message:create')" :icon="Plus" type="primary" @click="openDialog()">新建模板</el-button>
        </div>

        <el-table :data="tableData" stripe style="width: 100%">
            <el-table-column prop="code" label="模板编码" width="180" />
            <el-table-column prop="name" label="名称" width="180" show-overflow-tooltip />
            <el-table-column label="渠道" width="110">
                <template #default="scope">{{ channelLabel(scope.row.channel) }}</template>
            </el-table-column>
            <el-table-column prop="contentType" label="正文格式" width="90" />
            <el-table-column label="标题模板" min-width="180" show-overflow-tooltip>
                <template #default="scope">{{ scope.row.titleTemplate || '-' }}</template>
            </el-table-column>
            <el-table-column prop="providerTemplateId" label="供应商模板ID" width="150" show-overflow-tooltip />
            <el-table-column label="状态" width="90">
                <template #default="scope">
                    <el-tag :type="scope.row.status === 'enabled' ? 'success' : 'info'" size="small">
                        {{ scope.row.status === 'enabled' ? '启用' : '停用' }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column label="操作" width="240" fixed="right">
                <template #default="scope">
                    <el-button v-if="auth.hasPermission('message:view')" link @click="openDialog(scope.row)">查看</el-button>
                    <el-button v-if="auth.hasPermission('message:edit')" link type="primary" @click="openDialog(scope.row)">编辑</el-button>
                    <el-button v-if="auth.hasPermission('message:edit')" link type="warning" @click="toggle(scope.row)">
                        {{ scope.row.status === 'enabled' ? '停用' : '启用' }}
                    </el-button>
                    <el-button v-if="auth.hasPermission('message:delete')" link type="danger" @click="remove(scope.row)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div style="display: flex; justify-content: flex-end; margin-top: 10px;">
            <el-pagination :page-sizes="[15, 30, 50, 100]" layout="total, sizes, prev, pager, next"
                v-model:current-page="currentPage" v-model:page-size="pageSize" :default-page-size="15"
                :total="total" @size-change="loadData" @current-change="loadData" />
        </div>

        <el-dialog v-model="dialogVisible" :title="form.id ? '编辑模板' : '新建模板'" width="760" destroy-on-close>
            <el-form :model="form" label-width="110px">
                <el-form-item label="模板编码" required>
                    <el-input v-model="form.code" :disabled="!!form.id" placeholder="字母/数字/下划线/短横线" maxlength="64" />
                </el-form-item>
                <el-form-item label="渠道" required>
                    <el-select v-model="form.channel" :disabled="!!form.id" style="width: 100%" @change="onChannelChange">
                        <el-option v-for="opt in channelOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
                    </el-select>
                </el-form-item>
                <el-form-item label="模板名称" required>
                    <el-input v-model="form.name" maxlength="100" />
                </el-form-item>
                <el-form-item label="正文格式">
                    <el-radio-group v-model="form.contentType" :disabled="form.channel !== 'email'">
                        <el-radio value="TEXT">纯文本</el-radio>
                        <el-radio value="HTML">HTML（仅邮件）</el-radio>
                    </el-radio-group>
                </el-form-item>
                <el-form-item label="标题模板">
                    <el-input v-model="form.titleTemplate" placeholder="支持 {{变量名}}，邮件渠道必填" maxlength="500" />
                </el-form-item>
                <el-form-item label="正文模板" required>
                    <el-input v-model="form.contentTemplate" type="textarea" :rows="5"
                        placeholder="仅支持 {{变量名}} 简单占位符，禁止表达式" />
                </el-form-item>
                <el-form-item v-if="form.channel === 'sms'" label="供应商模板ID" required>
                    <el-input v-model="form.providerTemplateId" placeholder="短信供应商侧模板 ID" />
                </el-form-item>
                <el-form-item v-if="form.channel === 'sms'" label="短信签名">
                    <el-input v-model="form.signName" placeholder="缺省使用渠道配置签名" />
                </el-form-item>
                <el-form-item label="变量定义">
                    <div style="width: 100%">
                        <div v-for="(v, idx) in form.variables" :key="idx" style="display: flex; gap: 8px; margin-bottom: 6px;">
                            <el-input v-model="v.name" placeholder="变量名" style="width: 180px" />
                            <el-switch v-model="v.required" active-text="必填" inactive-text="可选" />
                            <el-input-number v-model="v.maxLength" :min="1" :max="20000" controls-position="right" style="width: 140px" />
                            <el-button link type="danger" @click="form.variables.splice(idx, 1)">删除</el-button>
                        </div>
                        <el-button link type="primary" @click="addVariable">+ 添加变量</el-button>
                    </div>
                </el-form-item>
                <el-form-item label="状态">
                    <el-radio-group v-model="form.status">
                        <el-radio value="enabled">启用</el-radio>
                        <el-radio value="disabled">停用</el-radio>
                    </el-radio-group>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="dialogVisible = false">取消</el-button>
                <el-button v-if="auth.hasPermission(form.id ? 'message:edit' : 'message:create')" type="primary" :loading="saving"
                    @click="save">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Search, Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '@/js/httpProxy.js'
import auth from '@/js/auth.js'

const channelOptions = [
    { value: 'inbox', label: '站内信' },
    { value: 'sms', label: '手机短信' },
    { value: 'email', label: '电子邮件' },
    { value: 'wxwork', label: '企业微信' },
    { value: 'dingtalk', label: '钉钉' }
]

const tableData = ref<any[]>([])
const queryParam = ref({ code: '', name: '', channel: '', status: '' })
const currentPage = ref(1)
const pageSize = ref(15)
const total = ref(0)
const dialogVisible = ref(false)
const saving = ref(false)

const emptyForm = () => ({
    id: '',
    code: '',
    channel: 'inbox',
    name: '',
    titleTemplate: '',
    contentTemplate: '',
    contentType: 'TEXT',
    providerTemplateId: '',
    signName: '',
    variables: [] as Array<{ name: string; required: boolean; maxLength: number }>,
    status: 'enabled'
})
const form = ref(emptyForm())

onMounted(() => loadData())

function channelLabel(code: string): string {
    return channelOptions.find(c => c.value === code)?.label || code
}

function onSearch() {
    currentPage.value = 1
    loadData()
}

function loadData() {
    const params: Record<string, any> = { current: currentPage.value, size: pageSize.value }
    Object.keys(queryParam.value).forEach(key => {
        const val = (queryParam.value as any)[key]
        if (val) params[key] = val
    })
    http.get('/message/template/list', { params }).then(({ data }) => {
        if (data.code === 200) {
            tableData.value = data.data?.data || []
            total.value = data.data?.total || 0
        } else {
            ElMessage.error(data.msg || '查询失败')
        }
    })
}

function openDialog(row?: any) {
    if (!row) {
        form.value = emptyForm()
        dialogVisible.value = true
        return
    }
    http.get('/message/template/detail', { params: { id: row.id } }).then(({ data }) => {
        if (data.code !== 200) {
            ElMessage.error(data.msg || '加载失败')
            return
        }
        const detail = data.data
        form.value = {
            id: detail.id,
            code: detail.code,
            channel: detail.channel,
            name: detail.name,
            titleTemplate: detail.titleTemplate || '',
            contentTemplate: detail.contentTemplate || '',
            contentType: detail.contentType || 'TEXT',
            providerTemplateId: detail.providerTemplateId || '',
            signName: detail.signName || '',
            variables: (detail.variables || []).map((v: any) => ({
                name: v.name,
                required: v.required !== false,
                maxLength: v.maxLength && v.maxLength > 0 ? v.maxLength : 2000
            })),
            status: detail.status || 'enabled'
        }
        dialogVisible.value = true
    })
}

function onChannelChange(val: string) {
    if (val !== 'email') {
        form.value.contentType = 'TEXT'
    }
    if (val !== 'sms') {
        form.value.providerTemplateId = ''
        form.value.signName = ''
    }
}

function addVariable() {
    form.value.variables.push({ name: '', required: true, maxLength: 2000 })
}

function save() {
    if (!form.value.code) {
        ElMessage.warning('请输入模板编码')
        return
    }
    if (!form.value.name) {
        ElMessage.warning('请输入模板名称')
        return
    }
    if (!form.value.contentTemplate) {
        ElMessage.warning('请输入正文模板')
        return
    }
    const payload = {
        ...form.value,
        variables: form.value.variables.filter(v => v.name && v.name.trim())
    }
    saving.value = true
    const request = form.value.id
        ? http.post('/message/template/update', payload)
        : http.post('/message/template/create', payload)
    request.then(({ data }) => {
        if (data.code === 200) {
            ElMessage.success('保存成功')
            dialogVisible.value = false
            loadData()
        } else {
            ElMessage.error(data.msg || '保存失败')
        }
    }).finally(() => {
        saving.value = false
    })
}

function toggle(row: any) {
    const nextStatus = row.status === 'enabled' ? 'disabled' : 'enabled'
    const formData = new FormData()
    formData.append('id', row.id)
    formData.append('status', nextStatus)
    http.post('/message/template/toggle', formData).then(({ data }) => {
        if (data.code === 200) {
            ElMessage.success(nextStatus === 'enabled' ? '已启用' : '已停用')
            loadData()
        } else {
            ElMessage.error(data.msg || '操作失败')
        }
    })
}

function remove(row: any) {
    ElMessageBox.confirm(`确认删除模板 ${row.code}（${channelLabel(row.channel)}）？`, '删除确认', { type: 'warning' }).then(() => {
        const formData = new FormData()
        formData.append('id', row.id)
        http.post('/message/template/delete', formData).then(({ data }) => {
            if (data.code === 200) {
                ElMessage.success('已删除')
                loadData()
            } else {
                ElMessage.error(data.msg || '删除失败')
            }
        })
    }).catch(() => {})
}
</script>
