<template>
    <el-dialog v-model="visible" :title="dialogTitle" width="min(1100px, 92vw)" top="5vh"
        :close-on-click-modal="false" :before-close="handleBeforeClose" append-to-body draggable
        class="role-permission-dialog" @closed="onClosed">
        <div v-loading="saving" element-loading-text="保存中...">
            <el-skeleton v-if="loading" :rows="10" animated />
            <el-result v-else-if="loadError" icon="error" title="加载失败" :sub-title="loadError">
                <template #extra>
                    <el-button type="primary" @click="loadView">重试</el-button>
                </template>
            </el-result>
            <template v-else-if="view">
                <div class="rp-head">
                    <div class="rp-head-main">
                        <span class="rp-role-name">{{ view.role.roleName }}</span>
                        <el-tag size="small" type="info">{{ view.role.roleCode }}</el-tag>
                        <span class="rp-meta">归属租户：{{ view.role.tenantName || view.role.tenantCode || '-' }}</span>
                        <span class="rp-meta">应用：</span>
                        <el-select v-model="activeApp" size="small" style="width: 220px" @change="onAppChange">
                            <el-option v-for="app in view.apps" :key="app.appCode"
                                :label="`${app.appName}（${app.appCode}）`" :value="app.appCode" />
                        </el-select>
                    </div>
                    <div class="rp-head-tags">
                        <el-tag v-if="protectedGrants.length" size="small" type="warning" effect="plain">
                            另有 {{ protectedGrants.length }} 条受保护授权（DENY / 通配 / 临时 / 不可转授），保存不会修改
                        </el-tag>
                        <el-tag v-if="roleAppCode === '*'" size="small" effect="plain">平台级角色</el-tag>
                    </div>
                    <el-alert v-if="!view.canGrant" type="warning" :closable="false" show-icon
                        title="当前账号无授权操作权限（role:grant），仅可查看" />
                </div>

                <div v-if="!view.apps.length" class="rp-empty-apps">
                    <el-empty description="角色所属租户下暂无可用应用" :image-size="72" />
                </div>
                <div v-else class="rp-body">
                    <div class="rp-left">
                        <el-input v-model="searchText" size="small" clearable placeholder="搜索菜单"
                            :prefix-icon="Search" @input="filterTree" />
                        <div class="rp-tree-tools">
                            <el-button link size="small" @click="toggleExpand">{{ expandAll ? '全部收起' : '全部展开' }}</el-button>
                            <el-button link size="small" :disabled="!view.canGrant" @click="checkAll">全选</el-button>
                            <el-button link size="small" :disabled="!view.canGrant" @click="clearAll">清空</el-button>
                        </div>
                        <div class="rp-tree-wrap">
                            <el-tree v-if="treeData.length" :key="treeKey" ref="treeRef" :data="treeData"
                                node-key="id" :show-checkbox="view.canGrant" :default-expand-all="expandAll"
                                :props="{ label: 'name', children: 'children' }" :filter-node-method="filterNode"
                                :expand-on-click-node="false" @check="onTreeCheck" @node-click="onNodeClick">
                                <template #default="{ data }">
                                    <span class="rp-node">
                                        <span class="rp-node-name">{{ data.name }}</span>
                                        <el-tag v-if="data.type === 'PAGE' && data.visible === false" size="small"
                                            type="info">隐藏页面</el-tag>
                                        <el-tag v-if="data.type === 'PAGE' && !data.registered" size="small"
                                            type="warning">未登记资源</el-tag>
                                        <el-tag v-if="data.sharedResource" size="small" effect="plain">共用资源</el-tag>
                                        <span v-if="data.resourceCode" class="rp-code">{{ data.resourceCode }}</span>
                                    </span>
                                </template>
                            </el-tree>
                            <el-empty v-else description="当前应用暂无菜单资源" :image-size="60" />

                            <div v-if="readonlyGrants.length" class="rp-section">
                                <div class="rp-section-title rp-section-toggle" @click="readonlyCollapsed = !readonlyCollapsed">
                                    <el-icon class="rp-section-arrow" :class="{ 'is-expanded': !readonlyCollapsed }">
                                        <CaretRight />
                                    </el-icon>
                                    <span>受保护 / 只读授权</span>
                                    <el-tag size="small" type="info" effect="plain">{{ readonlyGrants.length }}</el-tag>
                                </div>
                                <div v-show="!readonlyCollapsed">
                                    <div v-for="g in readonlyGrants" :key="`ro-${g.id}`" class="rp-readonly-row">
                                        <el-tag size="small" :type="g.effect === 'DENY' ? 'danger' : 'info'">{{ g.effect }}</el-tag>
                                        <span class="rp-res-code">{{ g.appCode }}:{{ g.resourceCode }}</span>
                                        <span class="rp-res-name">{{ g.actions.join(',') }}</span>
                                        <el-tag size="small" type="warning" effect="plain">{{ protectLabel(g.protectReason) }}</el-tag>
                                    </div>
                                </div>
                            </div>
                        </div>
                    </div>

                    <div class="rp-right">
                        <template v-if="activeSelected">
                            <div class="rp-right-title">
                                <span>{{ activeResourceTitle }}</span>
                                <el-tag v-if="activeResourceMeta?.status === 'DEPRECATED'" size="small" type="danger">已下线</el-tag>
                                <el-tag v-if="activeResourceMenu?.sharedResource" size="small" effect="plain">共用资源</el-tag>
                            </div>
                            <div class="rp-label">动作</div>
                            <el-checkbox-group v-model="activeSelected.actions" class="rp-actions" @change="onActionsChange">
                                <el-checkbox v-for="a in activeActions" :key="a.action" :value="a.action">
                                    {{ a.label || a.action }}
                                    <el-tag v-if="isHighRisk(a)" size="small" type="danger" effect="plain">高危</el-tag>
                                </el-checkbox>
                            </el-checkbox-group>
                            <el-alert v-if="activeMissingRead" type="warning" :closable="false" show-icon
                                title="已勾选写类动作但未勾选 read，读接口（元数据/列表查询）可能 403" />
                            <el-alert v-if="!activeRegistered" type="info" :closable="false" show-icon
                                title="该资源未登记资源目录/动作，默认授予 view；请尽快补登记" />
                            <div class="rp-label">数据范围</div>
                            <el-select v-model="activeSelected.dataScope" style="width: 220px" @change="onScopeChange">
                                <el-option v-for="s in scopeOptions" :key="s.value" :label="s.label" :value="s.value" />
                            </el-select>
                            <el-input v-if="activeSelected.dataScope === 'DEPT_LIST'" v-model="activeSelected.scopeDeptIdsText"
                                placeholder="部门编码，逗号分隔，如 D01,D02" style="width: 320px; margin-top: 8px" />
                            <div class="rp-hint">数据范围对该资源上的所有动作生效。</div>
                            <el-alert v-if="hasHighRiskSelected" type="warning" :closable="false" show-icon
                                title="已勾选高危动作（删除 / 授权等），保存前需要二次确认。" />
                        </template>
                        <el-empty v-else description="请选择左侧菜单或资源进行配置" :image-size="72" />
                    </div>
                </div>
            </template>
        </div>

        <template #footer>
            <div class="rp-footer">
                <div class="rp-summary">
                    已选 {{ selected.size }} 个资源 / {{ totalActions }} 个动作
                    <span v-if="lastPreview"> · 预演：影响 {{ lastPreview.affectedUsers }} 人，新增
                        {{ lastPreview.inserted }} / 修改 {{ lastPreview.updated }} / 删除 {{ lastPreview.deleted }}</span>
                </div>
                <div>
                    <el-button v-if="auth.hasPermission('role:grant')" :disabled="!canGrant || !dirty || saving"
                        :loading="previewing"
                        @click="handlePreview">预演影响</el-button>
                    <el-button :disabled="saving" @click="handleCancel">取消</el-button>
                    <el-button v-if="auth.hasPermission('role:grant')" type="primary"
                        :disabled="!canGrant || !dirty || saving" :loading="saving"
                        @click="handleSave">保存</el-button>
                </div>
            </div>
        </template>
    </el-dialog>

    <!-- 预演结果 -->
    <el-dialog v-model="previewVisible" title="授权变更预演" width="680px" append-to-body>
        <template v-if="lastPreview">
            <div class="rp-preview-summary">
                影响用户：{{ lastPreview.affectedUsers }} 人
                <span v-if="lastPreview.sampleUsers.length">（样例：{{ lastPreview.sampleUsers.join('、') }}）</span>
            </div>
            <el-table :data="lastPreview.diffs" size="small" max-height="340">
                <el-table-column label="变更" width="90">
                    <template #default="{ row }">
                        <el-tag size="small" :type="row.changeType === 'DELETE' ? 'danger' : 'success'">
                            {{ changeTypeLabel(row.changeType) }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="资源" min-width="200">
                    <template #default="{ row }">{{ row.appCode }}:{{ row.resourceCode }}</template>
                </el-table-column>
                <el-table-column label="动作增减" min-width="220">
                    <template #default="{ row }">
                        <span v-if="row.added.length" class="rp-add">+{{ row.added.join(',') }}</span>
                        <span v-if="row.removed.length" class="rp-remove">-{{ row.removed.join(',') }}</span>
                        <span v-if="!row.added.length && !row.removed.length">—</span>
                    </template>
                </el-table-column>
                <el-table-column label="数据范围" width="100">
                    <template #default="{ row }">{{ row.dataScopeChanged ? '变更' : '不变' }}</template>
                </el-table-column>
            </el-table>
            <el-empty v-if="!lastPreview.diffs.length" description="没有授权变化" :image-size="60" />
        </template>
    </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CaretRight, Search } from '@element-plus/icons-vue'
import { queryGrantView, type RoleGrantView, type RoleGrantViewGrant, type RoleGrantViewMenu } from '@/api/role'
import { previewRoleAllowGrants, replaceRoleAllowGrants, type Grant, type RoleAllowResult } from '@/api/authz'
import type { ResourceActionVo, ResourceVo } from '@/api/resource'
import auth from '@/js/auth.js'

const props = defineProps<{ roleId: string; roleName?: string }>()
const emit = defineEmits<{ close: [] }>()

interface SelectedResource {
    appCode: string
    resourceCode: string
    actions: string[]
    dataScope: string
    scopeDeptIdsText: string
}

interface MenuTreeNode extends RoleGrantViewMenu {
    children: MenuTreeNode[]
}

/** 高危动作兜底词表：资源未登记动作目录时仍能提示风险 */
const HIGH_RISK_ACTIONS = new Set(['delete', 'grant', 'revoke', 'reset', 'export_secret'])
const SCOPE_OPTIONS = [
    { value: 'SELF', label: 'SELF（本人）' },
    { value: 'DEPT', label: 'DEPT（本部门）' },
    { value: 'DEPT_TREE', label: 'DEPT_TREE（部门及下级）' },
    { value: 'DEPT_LIST', label: 'DEPT_LIST（指定部门）' },
    { value: 'ALL', label: 'ALL（全部数据）' },
    { value: 'NONE', label: 'NONE（无数据）' }
]

const visible = ref(true)
const loading = ref(true)
const loadError = ref('')
const saving = ref(false)
const previewing = ref(false)
const view = ref<RoleGrantView | null>(null)
const activeApp = ref('')
const activeKey = ref('')
const searchText = ref('')
const expandAll = ref(true)
const treeKey = ref(0)
const treeRef = ref<any>()
const lastPreview = ref<RoleAllowResult | null>(null)
const previewVisible = ref(false)
const baseline = ref('')
/** 受保护 / 只读授权默认收起 */
const readonlyCollapsed = ref(true)

const selected = reactive(new Map<string, SelectedResource>())
const protectedKeySet = ref<Set<string>>(new Set())
/** 应用切换前的值：用户取消确认时回退 */
let previousApp = ''

const scopeOptions = SCOPE_OPTIONS
const canGrant = computed(() => view.value?.canGrant === true)
const roleAppCode = computed(() => view.value?.role.appCode || '')
const protectedGrants = computed(() => (view.value?.grants || []).filter(g => !g.editable))
const readonlyGrants = computed(() => protectedGrants.value.slice().sort((a, b) =>
    `${a.appCode}:${a.resourceCode}`.localeCompare(`${b.appCode}:${b.resourceCode}`)))
const dialogTitle = computed(() => {
    const role = view.value?.role
    const name = role?.roleName || props.roleName || ''
    return role ? `角色权限配置 · ${name}（${role.roleCode}）` : '角色权限配置'
})

const pageMenus = computed(() => (view.value?.menus || []).filter(m =>
    m.type === 'PAGE' && !!m.resourceCode && m.appCode === activeApp.value))
const dirMenus = computed(() => (view.value?.menus || []).filter(m =>
    m.type === 'DIR' && m.appCode === activeApp.value))
const treeData = computed<MenuTreeNode[]>(() => buildTree([...dirMenus.value, ...pageMenus.value]))
/** 菜单（PAGE）绑定的资源键：仅这些资源由角色权限弹窗管辖 */
const governedKeySet = computed(() => new Set((view.value?.menus || [])
    .filter(m => m.type === 'PAGE' && !!m.resourceCode)
    .map(m => keyOf(m.appCode, m.resourceCode!))))

/**
 * 非菜单资源（AI 接口等 CAPABILITY）的既有授权：由各自的业务配置页（如 AI 接口权限）管辖，
 * 不在本弹窗展示/编辑，但保存是替换式的，必须原样透传，避免被误删。
 */
const passthroughGrants = ref<RoleGrantViewGrant[]>([])

const activeSelected = computed(() => activeKey.value ? selected.get(activeKey.value) || null : null)
const activeResourceMeta = computed(() => {
    if (!activeSelected.value) return null
    return findResource(activeSelected.value.appCode, activeSelected.value.resourceCode)
})
const activeResourceMenu = computed(() => {
    if (!activeSelected.value) return null
    return pageMenus.value.find(m => keyOf(m.appCode, m.resourceCode!) === activeKey.value) || null
})
const activeRegistered = computed(() => !!activeResourceMeta.value
    || activeResourceMenu.value?.registered === true)
const activeResourceTitle = computed(() => {
    if (!activeSelected.value) return ''
    const name = activeResourceMeta.value?.name
    return `${activeSelected.value.appCode}:${activeSelected.value.resourceCode}${name ? `（${name}）` : ''}`
})
const activeActions = computed<ResourceActionVo[]>(() => {
    if (!activeSelected.value) return []
    const meta = activeResourceMeta.value
    if (meta && meta.actions.length) {
        const map = new Map(meta.actions.map(a => [a.action, a]))
        for (const action of activeSelected.value.actions) {
            if (!map.has(action)) {
                map.set(action, { action, label: action, riskLevel: HIGH_RISK_ACTIONS.has(action) ? 'HIGH' : 'LOW' })
            }
        }
        return [...map.values()]
    }
    const actions = new Set([...activeSelected.value.actions, 'view'])
    return [...actions].map(action => ({
        action,
        label: action,
        riskLevel: HIGH_RISK_ACTIONS.has(action) ? 'HIGH' : 'LOW'
    }))
})
const hasHighRiskSelected = computed(() => !!activeSelected.value
    && activeSelected.value.actions.some(a => isHighRiskCode(a)))
/** 有写无读告警：仅当资源目录确实声明了 read 时提示，避免只写资源误报 */
const activeMissingRead = computed(() => {
    if (!activeSelected.value) return false
    const actions = new Set(activeSelected.value.actions)
    if (actions.has('*') || actions.has('read')) return false
    if (!['write', 'delete', 'export', 'import'].some(action => actions.has(action))) return false
    return (activeResourceMeta.value?.actions || []).some(action => action.action === 'read')
})
const totalActions = computed(() => {
    const actionSet = new Set<string>()
    selected.forEach(v => v.actions.forEach(a => actionSet.add(a)))
    return actionSet.size
})
const dirty = computed(() => serializeSelected() !== baseline.value)

onMounted(loadView)

async function loadView() {
    loading.value = true
    loadError.value = ''
    try {
        const res = await queryGrantView(props.roleId)
        view.value = res.data
        initFromView()
    } catch (e: any) {
        loadError.value = e?.message || '加载角色权限失败'
    } finally {
        loading.value = false
    }
}

function initFromView() {
    selected.clear()
    passthroughGrants.value = []
    lastPreview.value = null
    const grants = view.value?.grants || []
    for (const grant of grants) {
        if (!grant.editable || grant.effect !== 'ALLOW') continue
        if (!governedKeySet.value.has(keyOf(grant.appCode, grant.resourceCode))) {
            passthroughGrants.value.push(grant)
            continue
        }
        selected.set(keyOf(grant.appCode, grant.resourceCode), {
            appCode: grant.appCode,
            resourceCode: grant.resourceCode,
            actions: [...grant.actions],
            dataScope: grant.dataScope || 'SELF',
            scopeDeptIdsText: (grant.scopeDeptIds || []).join(',')
        })
    }
    // 只锁定「受保护/不可转授的 ALLOW」；DENY 与 ALLOW 是不同授权行，
    // DENY 不能阻止管理员为同一资源补授 ALLOW（保存时 DENY 由服务端保留）
    protectedKeySet.value = new Set(grants
        .filter(g => !g.editable && g.effect === 'ALLOW')
        .map(g => keyOf(g.appCode, g.resourceCode)))
    activeApp.value = defaultApp()
    previousApp = activeApp.value
    activeKey.value = ''
    searchText.value = ''
    baseline.value = serializeSelected()
    nextTick(() => syncTreeFromSelected())
}

function defaultApp(): string {
    const apps = view.value?.apps || []
    const roleApp = view.value?.role.appCode
    if (roleApp && apps.some(a => a.appCode === roleApp)) return roleApp
    const withGrant = apps.find(a => (view.value?.grants || []).some(g => g.appCode === a.appCode))
    if (withGrant) return withGrant.appCode
    const withMenu = apps.find(a => (view.value?.menus || []).some(m => m.appCode === a.appCode))
    return withMenu?.appCode || apps[0]?.appCode || ''
}

function serializeSelected(): string {
    return [...selected.entries()]
        .map(([key, value]) => `${key}|${[...value.actions].sort().join(',')}|${value.dataScope}`
            + `|${value.dataScope === 'DEPT_LIST' ? deptCodes(value).sort().join(',') : ''}`)
        .sort()
        .join('\n')
}

function deptCodes(value: SelectedResource): string[] {
    return (value.scopeDeptIdsText || '').split(',').map(code => code.trim()).filter(Boolean)
}

function keyOf(appCode: string, resourceCode: string): string {
    return `${appCode}\u0000${resourceCode}`
}

function findResource(appCode: string, resourceCode: string): ResourceVo | null {
    return (view.value?.resources || []).find(r => r.appCode === appCode && r.resourceCode === resourceCode) || null
}

function buildTree(menus: RoleGrantViewMenu[]): MenuTreeNode[] {
    const map = new Map<string, MenuTreeNode>()
    menus.forEach(menu => map.set(menu.id, { ...menu, children: [] }))
    const roots: MenuTreeNode[] = []
    map.forEach(node => {
        const parent = node.parentId ? map.get(node.parentId) : null
        if (parent) parent.children.push(node)
        else roots.push(node)
    })
    const sortNodes = (nodes: MenuTreeNode[]) => {
        nodes.sort((a, b) => (a.sequence ?? 0) - (b.sequence ?? 0))
        nodes.forEach(node => sortNodes(node.children))
    }
    sortNodes(roots)
    return roots
}

function defaultActionsFor(appCode: string, resourceCode: string): string[] {
    const meta = findResource(appCode, resourceCode)
    if (!meta || !meta.actions.length) return ['view']
    if (meta.actions.some(a => a.action === 'view')) return ['view']
    if (meta.actions.some(a => a.action === 'read')) return ['read']
    const lowRisk = meta.actions.find(a => a.riskLevel !== 'HIGH')
    return [(lowRisk || meta.actions[0]).action]
}

function addResource(appCode: string, resourceCode: string): boolean {
    const key = keyOf(appCode, resourceCode)
    if (protectedKeySet.value.has(key)) return false
    if (!selected.has(key)) {
        lastPreview.value = null
        selected.set(key, {
            appCode,
            resourceCode,
            actions: defaultActionsFor(appCode, resourceCode),
            dataScope: 'SELF',
            scopeDeptIdsText: ''
        })
    }
    return true
}

function removeResource(key: string) {
    if (selected.delete(key)) lastPreview.value = null
    if (activeKey.value === key) activeKey.value = ''
}

function syncSelectedFromTree() {
    const tree = treeRef.value
    if (!tree) return
    const checked = new Set<string>()
    for (const node of tree.getCheckedNodes(false) || []) {
        if (node.type === 'PAGE' && node.resourceCode) {
            checked.add(keyOf(node.appCode, node.resourceCode))
        }
    }
    for (const menu of pageMenus.value) {
        const key = keyOf(menu.appCode, menu.resourceCode!)
        if (protectedKeySet.value.has(key)) {
            selected.delete(key)
            continue
        }
        if (checked.has(key)) addResource(menu.appCode, menu.resourceCode!)
        else removeResource(key)
    }
}

function syncTreeFromSelected() {
    const tree = treeRef.value
    if (!tree) return
    const checkedIds = pageMenus.value
        .filter(menu => menu.resourceCode && selected.has(keyOf(menu.appCode, menu.resourceCode)))
        .map(menu => menu.id)
    tree.setCheckedKeys(checkedIds)
}

function onTreeCheck(node: MenuTreeNode) {
    syncSelectedFromTree()
    if (node.type === 'PAGE' && node.resourceCode) {
        const key = keyOf(node.appCode, node.resourceCode)
        activeKey.value = selected.has(key) ? key : ''
    }
    nextTick(syncTreeFromSelected)
}

function onNodeClick(node: MenuTreeNode) {
    if (node.type === 'DIR' || !node.resourceCode) return
    const key = keyOf(node.appCode, node.resourceCode)
    if (selected.has(key)) activeKey.value = key
}

function onActionsChange() {
    lastPreview.value = null
    if (!activeSelected.value) return
    if (!activeSelected.value.actions.length) {
        removeResource(activeKey.value)
    }
    nextTick(syncTreeFromSelected)
}

function onScopeChange() {
    lastPreview.value = null
}

function toggleExpand() {
    expandAll.value = !expandAll.value
    treeKey.value++
    nextTick(() => {
        syncTreeFromSelected()
        filterTree()
    })
}

function filterTree() {
    treeRef.value?.filter(searchText.value)
}

function filterNode(value: string, data: MenuTreeNode): boolean {
    if (!value) return true
    const keyword = value.trim().toLowerCase()
    return data.name.toLowerCase().includes(keyword)
        || (data.resourceCode || '').toLowerCase().includes(keyword)
}

function checkAll() {
    for (const menu of pageMenus.value) {
        const key = keyOf(menu.appCode, menu.resourceCode!)
        if (protectedKeySet.value.has(key)) continue
        const meta = findResource(menu.appCode, menu.resourceCode!)
        if (meta?.status === 'DEPRECATED') continue
        addResource(menu.appCode, menu.resourceCode!)
    }
    nextTick(syncTreeFromSelected)
}

function clearAll() {
    for (const key of [...selected.keys()]) {
        if (selected.get(key)?.appCode === activeApp.value) selected.delete(key)
    }
    activeKey.value = ''
    nextTick(syncTreeFromSelected)
}

async function onAppChange(nextApp: string) {
    if (nextApp === previousApp) return
    if (dirty.value) {
        try {
            await ElMessageBox.confirm('当前存在未保存的修改，切换应用后请记得一并保存，是否继续？',
                '提示', { type: 'warning' })
        } catch {
            activeApp.value = previousApp
            return
        }
    }
    previousApp = nextApp
    activeKey.value = ''
    searchText.value = ''
    lastPreview.value = null
    nextTick(() => {
        filterTree()
        syncTreeFromSelected()
    })
}

function validateBeforeSave(): boolean {
    for (const value of selected.values()) {
        if (value.dataScope === 'DEPT_LIST' && deptCodes(value).length === 0) {
            activeApp.value = value.appCode
            activeKey.value = keyOf(value.appCode, value.resourceCode)
            ElMessage.warning(`资源 ${value.appCode}:${value.resourceCode} 选择了 DEPT_LIST，请填写部门编码`)
            return false
        }
        if (!value.actions.length) {
            ElMessage.warning(`资源 ${value.appCode}:${value.resourceCode} 未选择动作`)
            return false
        }
    }
    return true
}

function buildPayload(): Grant[] {
    const governed: Grant[] = [...selected.values()].map(value => ({
        subjectType: 'ROLE',
        subjectId: props.roleId,
        appCode: value.appCode,
        resourceCode: value.resourceCode,
        actions: JSON.stringify([...new Set(value.actions)].sort()),
        effect: 'ALLOW' as const,
        dataScope: value.dataScope || 'SELF',
        scopeDeptIds: value.dataScope === 'DEPT_LIST' ? JSON.stringify(deptCodes(value)) : null,
        status: 'ACTIVE'
    }))
    // 非菜单资源（AI 接口等）的授权不由本弹窗管辖，原样回传以保留
    const untouched: Grant[] = passthroughGrants.value.map(grant => ({
        subjectType: 'ROLE',
        subjectId: props.roleId,
        appCode: grant.appCode,
        resourceCode: grant.resourceCode,
        actions: JSON.stringify([...new Set(grant.actions)].sort()),
        effect: 'ALLOW' as const,
        dataScope: grant.dataScope || 'SELF',
        scopeDeptIds: grant.scopeDeptIds?.length ? JSON.stringify(grant.scopeDeptIds) : null,
        status: 'ACTIVE'
    }))
    return [...governed, ...untouched]
}

function hasAnyHighRiskSelected(): boolean {
    for (const value of selected.values()) {
        if (value.actions.some(action => isHighRiskCode(action))) return true
    }
    return false
}

function isHighRiskCode(action: string): boolean {
    return HIGH_RISK_ACTIONS.has(action)
}

function isHighRisk(action: ResourceActionVo): boolean {
    return action.riskLevel === 'HIGH' || isHighRiskCode(action.action)
}

function changeTypeLabel(type: string): string {
    if (type === 'INSERT') return '新增'
    if (type === 'DELETE') return '删除'
    return '修改'
}

function protectLabel(reason?: string | null): string {
    const labels: Record<string, string> = {
        DENY: '封禁授权',
        WILDCARD_RESOURCE: '通配资源',
        WILDCARD_ACTION: '通配动作',
        TIME_WINDOW: '临时授权',
        INACTIVE: '已停用',
        NOT_DELEGABLE: '超出转授权限',
        DEPRECATED: '资源已下线'
    }
    return labels[reason || ''] || '只读'
}

async function handlePreview() {
    if (!canGrant.value || !validateBeforeSave()) return
    previewing.value = true
    try {
        const res = await previewRoleAllowGrants(props.roleId, buildPayload(), view.value?.revision)
        lastPreview.value = res.data
        previewVisible.value = true
    } catch (e: any) {
        await handleRevisionConflict(e)
    } finally {
        previewing.value = false
    }
}

async function handleSave() {
    if (!canGrant.value || !validateBeforeSave()) return
    if (hasAnyHighRiskSelected()) {
        try {
            await ElMessageBox.confirm('本次保存包含高危动作（删除 / 授权等），确认继续？', '高危操作确认',
                { type: 'warning' })
        } catch {
            return
        }
    }
    let preview: RoleAllowResult | null = null
    try {
        const res = await previewRoleAllowGrants(props.roleId, buildPayload(), view.value?.revision)
        preview = res.data
        lastPreview.value = preview
    } catch (e: any) {
        if (await handleRevisionConflict(e)) return
        // 预演失败不阻断保存，由后端最终校验兜底
    }
    if (preview && preview.inserted + preview.updated + preview.deleted === 0) {
        ElMessage.info('权限没有变化，无需保存')
        return
    }
    if (preview) {
        try {
            await ElMessageBox.confirm(
                `保存后将影响 ${preview.affectedUsers} 人：新增 ${preview.inserted} / 修改 ${preview.updated} / 删除 ${preview.deleted} 条授权。确认保存？`,
                '确认保存', { type: 'info' })
        } catch {
            return
        }
    }
    saving.value = true
    try {
        await replaceRoleAllowGrants(props.roleId, buildPayload(), '角色权限配置', view.value?.revision)
        ElMessage.success('保存成功，权限将在 2 秒内全实例生效')
        visible.value = false
    } catch (e: any) {
        await handleRevisionConflict(e)
        // 保留当前编辑态，错误信息由请求拦截器提示
    } finally {
        saving.value = false
    }
}

/** 返回 true 表示已处理并发冲突（409）并终止本次操作 */
async function handleRevisionConflict(error: any): Promise<boolean> {
    const conflict = error?.code === 409 || /已被他人修改/.test(error?.message || '')
    if (!conflict) return false
    try {
        await ElMessageBox.confirm('权限已被他人修改，需要刷新后重新配置。是否立即刷新？', '权限已被修改',
            { type: 'warning', confirmButtonText: '刷新', cancelButtonText: '留在当前页' })
        await loadView()
    } catch {
        // 用户选择留在当前页
    }
    return true
}

function confirmDiscard(): Promise<boolean> {
    if (!dirty.value) return Promise.resolve(true)
    return ElMessageBox.confirm('存在未保存的修改，确定关闭吗？', '提示', { type: 'warning' })
        .then(() => true)
        .catch(() => false)
}

async function handleCancel() {
    if (await confirmDiscard()) visible.value = false
}

function handleBeforeClose(done: () => void) {
    confirmDiscard().then(ok => {
        if (ok) done()
    })
}

function onClosed() {
    emit('close')
}
</script>

<style scoped>
.rp-head {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding-bottom: 10px;
    border-bottom: 1px solid var(--el-border-color-lighter);
}

.rp-head-main {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 10px;
}

.rp-role-name {
    font-size: 16px;
    font-weight: 600;
}

.rp-meta {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

.rp-head-tags {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
}

.rp-body {
    display: flex;
    gap: 12px;
    margin-top: 12px;
    min-height: 360px;
}

.rp-empty-apps {
    padding: 40px 0;
}

.rp-left {
    width: 44%;
    min-width: 340px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 4px;
    padding: 10px;
    box-sizing: border-box;
}

.rp-tree-tools {
    display: flex;
    align-items: center;
    gap: 4px;
    margin: 6px 0 0;
}

.rp-tree-wrap {
    max-height: 56vh;
    overflow: auto;
    margin-top: 6px;
}

.rp-node {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    min-width: 0;
}

.rp-node-name {
    white-space: nowrap;
}

.rp-code {
    font-size: 11px;
    color: var(--el-text-color-placeholder);
}

.rp-section {
    margin-top: 12px;
    border-top: 1px dashed var(--el-border-color-lighter);
    padding-top: 8px;
}

.rp-section-title {
    font-size: 12px;
    font-weight: 600;
    color: var(--el-text-color-secondary);
    margin-bottom: 6px;
}

.rp-section-toggle {
    display: flex;
    align-items: center;
    gap: 6px;
    cursor: pointer;
    user-select: none;
}

.rp-section-toggle:hover {
    color: var(--el-color-primary);
}

.rp-section-arrow {
    transition: transform 0.2s ease;
}

.rp-section-arrow.is-expanded {
    transform: rotate(90deg);
}

.rp-readonly-row {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 4px 6px;
    border-radius: 4px;
    cursor: default;
    font-size: 12px;
}

.rp-res-code {
    font-family: monospace;
    color: var(--el-color-primary);
}

.rp-res-name {
    color: var(--el-text-color-secondary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.rp-right {
    flex: 1;
    min-width: 0;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 4px;
    padding: 12px;
    box-sizing: border-box;
}

.rp-right-title {
    display: flex;
    align-items: center;
    gap: 8px;
    font-weight: 600;
    margin-bottom: 12px;
    flex-wrap: wrap;
}

.rp-label {
    font-size: 13px;
    font-weight: 600;
    margin: 12px 0 6px;
}

.rp-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 14px;
}

.rp-hint {
    margin-top: 8px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

.rp-footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
}

.rp-summary {
    font-size: 12px;
    color: var(--el-text-color-secondary);
    text-align: left;
}

.rp-preview-summary {
    margin-bottom: 10px;
    font-size: 13px;
}

.rp-add {
    color: var(--el-color-success);
    margin-right: 8px;
}

.rp-remove {
    color: var(--el-color-danger);
}

@media (max-width: 1100px) {
    .rp-body {
        flex-direction: column;
    }

    .rp-left {
        width: 100%;
        min-width: 0;
    }

    .rp-tree-wrap {
        max-height: 40vh;
    }
}
</style>
