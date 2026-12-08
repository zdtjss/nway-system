<template>
  <el-dialog :model-value="visible" :title="dialogTitle" width="960px" :close-on-click-modal="false"
             @update:model-value="emit('update:visible', $event)">
    <div v-if="loading" class="coverage-loading">正在诊断…</div>
    <template v-else-if="coverage">
      <div class="coverage-summary">
        <span>共 {{ coverage.roleCount }} 个角色，其中 {{ coverage.coveredRoleCount }} 个角色可调用全部成员接口</span>
        <el-tag v-if="coverage.roleTruncated" size="small" type="warning">
          仅展示前 {{ coverage.maxRoles }} 个角色
        </el-tag>
      </div>
      <el-table v-if="rows.length && coverage.members.length" :data="rows" size="small" border
                max-height="58vh">
        <el-table-column label="角色" min-width="180" fixed>
          <template #default="{ row }">
            <div class="role-cell">
              <span class="role-name">{{ row.roleName || row.roleCode }}</span>
              <span class="role-code">{{ row.roleCode }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column v-for="(member, index) in coverage.members" :key="member.stepNo ?? index"
                         :label="member.name || member.interfaceCode" min-width="130">
          <template #header>
            <div class="member-head">
              <span>{{ member.name || member.interfaceCode }}</span>
              <span class="member-sub">
                #{{ member.stepNo ?? '-' }} · {{ member.role === 'TARGET' ? '主目标' : '只读' }}
              </span>
            </div>
          </template>
          <template #default="{ row }">
            <el-tag size="small" :type="statusTag(row.permissions[memberKey(member)])">
              {{ statusLabel(row.permissions[memberKey(member)]) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="覆盖" width="90" align="center" fixed="right">
          <template #default="{ row }">
            <el-tag size="small" :type="row.covered ? 'success' : 'info'">
              {{ row.covered ? '全部' : '部分' }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else :description="coverage.members.length ? '暂无可用角色' : '组内暂无成员接口'" />
      <div class="coverage-tip">
        仅统计角色级授权（含“全部 AI 接口”分组授权），DENY 优先于 ALLOW；公开模式接口对所有角色可用。
        用户/岗位级授权与超级管理员不在矩阵内，运行期仍逐接口校验。
      </div>
    </template>
    <el-empty v-else description="暂无诊断结果" />
    <template #footer>
      <el-button @click="emit('update:visible', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { AiGroupPermissionCoverage } from '@/api/ai'

const props = defineProps<{
  visible: boolean
  groupName?: string
  coverage: AiGroupPermissionCoverage | null
  loading?: boolean
}>()

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
}>()

const dialogTitle = computed(() =>
  props.groupName ? `权限覆盖诊断：${props.groupName}` : '权限覆盖诊断')

/** 成员列键：步骤号唯一，缺失时退回接口编码 */
function memberKey(member: { stepNo?: number; interfaceCode: string }) {
  return member.stepNo === undefined ? member.interfaceCode : String(member.stepNo)
}

/** 角色为行、成员接口为列：每个单元格取该角色对成员的最终授权状态 */
const rows = computed(() => (props.coverage?.roles || []).map((role) => {
  const permissions: Record<string, string> = {}
  let covered = true
  ;(props.coverage?.members || []).forEach((member) => {
    const status = member.permissions?.[role.roleId] || 'NONE'
    permissions[memberKey(member)] = status
    if (status !== 'ALLOW' && status !== 'PUBLIC') {
      covered = false
    }
  })
  return {
    ...role,
    permissions,
    covered: covered && !!props.coverage?.members.length
  }
}))

function statusLabel(status?: string) {
  if (status === 'ALLOW') return '有权限'
  if (status === 'PUBLIC') return '公开'
  if (status === 'DENY') return '拒绝'
  if (status === 'UNAVAILABLE') return '不可用'
  return '无权限'
}

function statusTag(status?: string) {
  if (status === 'ALLOW') return 'success'
  if (status === 'PUBLIC') return 'info'
  if (status === 'DENY') return 'danger'
  if (status === 'UNAVAILABLE') return 'warning'
  return 'info'
}
</script>

<style scoped>
.coverage-loading {
  padding: 24px 0;
  color: #98a1b3;
  font-size: 13px;
}

.coverage-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  color: #5a6579;
  font-size: 12px;
}

.role-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.role-name {
  color: #2f3a52;
  font-weight: 600;
}

.role-code {
  color: #98a1b3;
  font-size: 11px;
  font-family: Consolas, Monaco, monospace;
}

.member-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  line-height: 1.4;
}

.member-sub {
  color: #98a1b3;
  font-size: 11px;
  font-weight: 400;
}

.coverage-tip {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed #e8ecf3;
  color: #98a1b3;
  font-size: 12px;
  line-height: 1.7;
}
</style>
