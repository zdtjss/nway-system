<template>
  <el-dialog :model-value="visible" title="发布检查" width="640px" :close-on-click-modal="false"
             @update:model-value="emit('update:visible', $event)">
    <div v-if="check" class="check-body">
      <div v-for="error in check.errors" :key="error" class="check-row error">
        <el-icon><CircleClose /></el-icon>
        <span>{{ error }}</span>
      </div>
      <div v-for="warning in check.warnings" :key="warning" class="check-row warning">
        <el-icon><WarningFilled /></el-icon>
        <span>{{ warning }}</span>
      </div>
      <div v-if="!check.errors.length && !check.warnings.length" class="check-row ok">
        <el-icon><CircleCheck /></el-icon>
        <span>检查通过，可以发布</span>
      </div>
      <div class="check-facts">
        <span :class="{ bad: !check.targetPublished }">主目标接口已发布</span>
        <span :class="{ bad: !check.membersPublished }">成员接口已发布</span>
        <span :class="{ bad: !check.writeRuleValid }">写接口最多 1 个且为主目标</span>
        <span :class="{ bad: !check.tenantValid }">成员在租户内可见</span>
        <span :class="{ warn: !check.fieldThresholdValid }">
          用户填写字段 {{ check.userFilledFieldCount }} / {{ check.maxUserFields }}
          <template v-if="!check.fieldThresholdValid">（仅提示，不阻断发布）</template>
        </span>
        <span>{{ check.readOnly ? '只读组' : '含 1 个写操作（提交时确认）' }}</span>
      </div>
    </div>
    <div v-else class="check-empty">正在检查…</div>
    <template #footer>
      <el-button @click="emit('update:visible', false)">关闭</el-button>
      <el-button type="primary" :loading="publishing" :disabled="!check || !check.passed"
                 @click="emit('confirm')">
        确认发布
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { CircleCheck, CircleClose, WarningFilled } from '@element-plus/icons-vue'
import type { AiGroupPublishCheck } from '@/api/ai'

defineProps<{
  visible: boolean
  check: AiGroupPublishCheck | null
  publishing?: boolean
}>()

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
  (e: 'confirm'): void
}>()
</script>

<style scoped>
.check-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.check-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
}

.check-row.error {
  color: #f23c3c;
}

.check-row.warning {
  color: #d9822b;
}

.check-row.ok {
  color: #00a854;
}

.check-facts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed #e8ecf3;
  color: #667085;
  font-size: 12px;
}

.check-facts .bad {
  color: #f23c3c;
  font-weight: 600;
}

.check-facts .warn {
  color: #d9822b;
}

.check-empty {
  color: #98a1b3;
  font-size: 13px;
}
</style>
