<template>
  <div class="if-candidates" :class="{ 'is-compact': compact }">
    <div class="if-head">
      <div class="if-title">找到多个可能的接口</div>
      <div class="if-sub">{{ subtitle }}</div>
    </div>
    <div class="if-list">
      <button v-for="candidate in candidates" :key="candidate.interfaceCode" type="button"
              class="if-item" :class="{ 'is-selected': selectedCode === candidate.interfaceCode }"
              :disabled="itemDisabled" @click="emit('select', candidate)">
        <span class="if-mark">
          <el-icon v-if="selectedCode === candidate.interfaceCode"><Check /></el-icon>
        </span>
        <span class="if-main">
          <span class="if-row">
            <span class="if-name">{{ candidate.name }}</span>
            <span class="if-code">{{ candidate.interfaceCode }}</span>
            <span v-if="scoreLabel(candidate)" class="if-score">{{ scoreLabel(candidate) }}</span>
          </span>
          <span v-if="candidate.description" class="if-desc">{{ candidate.description }}</span>
          <span class="if-meta">
            <span v-if="candidate.appCode">{{ candidate.appCode }}</span>
            <span v-if="fieldText(candidate)">入参：{{ fieldText(candidate) }}</span>
          </span>
        </span>
        <span class="if-action">
          {{ selectedCode === candidate.interfaceCode ? '已选择' : '使用' }}
        </span>
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { inputFieldLabel } from '@/utils/aiView'
import type { AiInterfaceCandidate } from '@/utils/aiTool'

const props = withDefaults(defineProps<{
  candidates: AiInterfaceCandidate[]
  disabled?: boolean
  selectedCode?: string
  compact?: boolean
}>(), {
  disabled: false,
  selectedCode: '',
  compact: false
})

const emit = defineEmits<{
  (e: 'select', candidate: AiInterfaceCandidate): void
}>()

const itemDisabled = computed(() => props.disabled || !!props.selectedCode)

const subtitle = computed(() => {
  if (props.selectedCode) return '已按所选接口继续。'
  if (props.disabled) return '回复结束后可选择要使用的接口。'
  return '点击选择后继续，无需再描述一遍。'
})

/** 候选卡片只展示前几个入参中文名，完整字段仍由后端 Schema 约束。 */
function fieldText(candidate: AiInterfaceCandidate): string {
  const fields = Array.isArray(candidate.inputSchema) ? candidate.inputSchema : []
  return fields
    .map((field) => inputFieldLabel(field))
    .filter((label) => !!label)
    .slice(0, 4)
    .join('、')
}

function scoreLabel(candidate: AiInterfaceCandidate): string {
  const score = candidate.score
  if (typeof score !== 'number' || !Number.isFinite(score) || score <= 0) return ''
  return `${Math.round(score * 100)}%`
}
</script>

<style scoped>
.if-candidates {
  margin-bottom: 10px;
  padding: 12px;
  border: 1px solid #e3e9f7;
  border-radius: 12px;
  background: linear-gradient(180deg, #f8faff 0%, #f5f8fe 100%);
}

.if-head {
  margin-bottom: 10px;
}

.if-title {
  color: #2f3a52;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
}

.if-sub {
  margin-top: 2px;
  color: #8b95a7;
  font-size: 11.5px;
  line-height: 1.5;
}

.if-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.if-item {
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

.if-item:hover:not(:disabled) {
  border-color: #b9c8f2;
  box-shadow: 0 6px 16px -12px rgba(79, 124, 255, 0.5);
}

.if-item.is-selected {
  border-color: #7aa7ff;
  background: #f5f8ff;
}

.if-item:disabled {
  cursor: default;
}

.if-item:disabled:not(.is-selected) {
  opacity: 0.6;
}

.if-mark {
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

.if-item.is-selected .if-mark {
  border-color: #7aa7ff;
  background: #eaf1ff;
}

.if-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.if-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.if-name {
  color: #2f3a52;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
}

.if-code {
  padding: 1px 6px;
  border-radius: 6px;
  background: #f2f5fb;
  color: #7c879c;
  font-size: 10.5px;
  font-family: Consolas, Monaco, monospace;
  line-height: 1.6;
}

.if-score {
  padding: 1px 6px;
  border-radius: 999px;
  background: #eef4ff;
  color: #3b5bdb;
  font-size: 10.5px;
  line-height: 1.6;
}

.if-desc {
  color: #6b7488;
  font-size: 12px;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.if-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  color: #9aa3b5;
  font-size: 11px;
  line-height: 1.5;
}

.if-action {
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

.if-item.is-selected .if-action {
  border-color: #b9c8f2;
  background: #eaf1ff;
}

.if-candidates.is-compact {
  padding: 10px;
}

.is-compact .if-item {
  padding: 8px 10px;
}

.is-compact .if-title {
  font-size: 12.5px;
}

.is-compact .if-name {
  font-size: 12.5px;
}

.is-compact .if-desc {
  -webkit-line-clamp: 1;
}
</style>
