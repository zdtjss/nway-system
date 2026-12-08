<template>
  <div class="group-candidates" :class="{ 'is-compact': compact }">
    <div class="gc-head">
      <div class="gc-title">匹配到业务能力组</div>
      <div class="gc-sub">{{ subtitle }}</div>
    </div>
    <div class="gc-list">
      <button v-for="group in groups" :key="group.groupCode" type="button" class="gc-item"
              :class="{ 'is-selected': selectedCode === group.groupCode }" :disabled="itemDisabled"
              @click="emit('select', group)">
        <span class="gc-mark">
          <el-icon v-if="selectedCode === group.groupCode"><Check /></el-icon>
        </span>
        <span class="gc-main">
          <span class="gc-row">
            <span class="gc-name">{{ group.name }}</span>
            <span class="gc-code">{{ group.groupCode }}</span>
            <el-tag v-if="group.riskLevel" size="small" :type="riskTag(group.riskLevel)">
              {{ riskLabel(group.riskLevel) }}
            </el-tag>
            <span v-if="group.score" class="gc-score">{{ Math.round(group.score * 100) }}%</span>
          </span>
          <span v-if="group.description" class="gc-desc">{{ group.description }}</span>
          <span class="gc-chain">
            <template v-for="(step, index) in group.steps || []" :key="step.stepNo || index">
              <span v-if="index" class="gc-arrow">→</span>
              <span class="gc-step" :class="{ 'is-write': step.write }">
                {{ step.name || step.interfaceCode }}
                <em v-if="step.role === 'TARGET'">主目标</em>
              </span>
            </template>
          </span>
          <span class="gc-meta">
            <span>{{ group.stepCount || (group.steps || []).length }} 个步骤</span>
            <span v-if="group.writeCount">1 个写操作（提交时确认）</span>
            <span v-else>只读能力组</span>
          </span>
        </span>
        <span class="gc-action">{{ selectedCode === group.groupCode ? '已选择' : '使用此能力' }}</span>
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Check } from '@element-plus/icons-vue'
import type { AiGroupCandidate } from '@/utils/aiTool'

const props = withDefaults(defineProps<{
  groups: AiGroupCandidate[]
  disabled?: boolean
  selectedCode?: string
  compact?: boolean
}>(), {
  disabled: false,
  selectedCode: '',
  compact: false
})

const emit = defineEmits<{
  (e: 'select', group: AiGroupCandidate): void
}>()

const itemDisabled = computed(() => props.disabled || !!props.selectedCode)
const subtitle = computed(() => {
  if (props.selectedCode) return '已按所选能力组继续。'
  if (props.disabled) return '回复结束后可选择要使用的能力组。'
  return '业务能力组会按步骤提示执行，写操作仍会单独确认。'
})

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
</script>

<style scoped>
.group-candidates {
  margin-bottom: 10px;
  padding: 12px;
  border: 1px solid #e3e9f7;
  border-radius: 12px;
  background: linear-gradient(180deg, #f8faff 0%, #f5f8fe 100%);
}

.gc-head {
  margin-bottom: 10px;
}

.gc-title {
  color: #2f3a52;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
}

.gc-sub {
  margin-top: 2px;
  color: #8b95a7;
  font-size: 11.5px;
  line-height: 1.5;
}

.gc-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.gc-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid #e6ebf5;
  border-radius: 10px;
  background: #fff;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  transition: border-color 0.16s, box-shadow 0.16s, background-color 0.16s;
}

.gc-item:hover:not(:disabled) {
  border-color: #b9c8f2;
  box-shadow: 0 6px 16px -12px rgba(79, 124, 255, 0.5);
}

.gc-item.is-selected {
  border-color: #7aa7ff;
  background: #f5f8ff;
}

.gc-item:disabled {
  cursor: default;
}

.gc-item:disabled:not(.is-selected) {
  opacity: 0.6;
}

.gc-mark {
  flex: 0 0 auto;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  margin-top: 2px;
  border: 1px solid #d7dfef;
  border-radius: 50%;
  color: #2f6bff;
  font-size: 12px;
}

.gc-item.is-selected .gc-mark {
  border-color: #7aa7ff;
  background: #eaf1ff;
}

.gc-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.gc-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.gc-name {
  color: #2f3a52;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
}

.gc-code {
  padding: 1px 6px;
  border-radius: 6px;
  background: #f2f5fb;
  color: #7c879c;
  font-size: 10.5px;
  font-family: Consolas, Monaco, monospace;
  line-height: 1.6;
}

.gc-score {
  padding: 1px 6px;
  border-radius: 999px;
  background: #eef4ff;
  color: #3b5bdb;
  font-size: 10.5px;
  line-height: 1.6;
}

.gc-desc {
  color: #6b7488;
  font-size: 12px;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.gc-chain {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}

.gc-step {
  padding: 1px 7px;
  border: 1px solid #e3e9f7;
  border-radius: 999px;
  color: #40527f;
  font-size: 11px;
  line-height: 18px;
}

.gc-step.is-write {
  border-color: #f6dada;
  color: #c43737;
}

.gc-step em {
  margin-left: 4px;
  color: #98a1b3;
  font-style: normal;
  font-size: 10px;
}

.gc-arrow {
  color: #b4bccc;
  font-size: 11px;
}

.gc-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  color: #9aa3b5;
  font-size: 11px;
  line-height: 1.5;
}

.gc-action {
  flex: 0 0 auto;
  margin-top: 2px;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid #dbe5f7;
  color: #3b5bdb;
  background: #f7faff;
  font-size: 11px;
  line-height: 18px;
}

.gc-item.is-selected .gc-action {
  border-color: #b9c8f2;
  background: #eaf1ff;
}

.group-candidates.is-compact {
  padding: 10px;
}

.is-compact .gc-item {
  padding: 8px 10px;
}

.is-compact .gc-desc {
  -webkit-line-clamp: 1;
}

.is-compact .gc-chain {
  display: none;
}
</style>
