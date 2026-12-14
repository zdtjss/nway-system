<template>
  <el-dialog v-model="visible" :title="dialogTitle" width="min(1040px, 94vw)" :close-on-click-modal="false"
             class="confirm-dialog" @closed="onConfirmClosed">
    <div class="confirm-body">
      <div class="confirm-tip">以下操作会修改业务数据，请核对参数后执行。</div>
      <div v-for="form in confirmForms" :key="form.toolCallId" class="confirm-section">
        <div class="confirm-title">
          <span class="confirm-name">{{ form.interfaceName || toolLabel(form.name) }}</span>
          <span v-if="form.interfaceCode" class="confirm-code">{{ form.interfaceCode }}</span>
          <el-tag v-if="form.riskLevel === 'HIGH_RISK'" size="small" type="danger">高风险</el-tag>
        </div>
        <el-form label-width="120px" label-position="left">
          <el-form-item v-for="field in form.submittedFields" :key="field.key" :label="field.label"
                        :required="field.required">
            <el-select v-if="isEnum(field)" v-model="form.args[field.key]" clearable style="width: 100%">
              <el-option v-for="opt in field.options || []" :key="String(opt.value)"
                         :label="opt.label" :value="opt.value" />
            </el-select>
            <el-select v-else-if="field.type === 'MULTI_ENUM'" v-model="form.args[field.key]"
                       multiple clearable style="width: 100%">
              <el-option v-for="opt in field.options || []" :key="String(opt.value)"
                         :label="opt.label" :value="opt.value" />
            </el-select>
            <el-switch v-else-if="field.type === 'BOOLEAN'" v-model="form.args[field.key]" />
            <el-input-number v-else-if="field.type === 'INTEGER' || field.type === 'NUMBER'"
                             v-model="form.args[field.key]" style="width: 100%"
                             :precision="field.type === 'INTEGER' ? 0 : 2" />
            <el-date-picker v-else-if="field.type === 'DATE'" v-model="form.args[field.key]"
                            type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            <el-date-picker v-else-if="field.type === 'DATETIME'" v-model="form.args[field.key]"
                            type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            <el-input v-else-if="field.type === 'TEXT'" v-model="form.args[field.key]"
                      type="textarea" :rows="3" />
            <div v-else-if="field.type === 'FILE' || field.type === 'FILE_ARRAY'" class="file-field">
              <el-tag v-if="form.args[field.key]" type="info">{{ form.args[field.key] }}</el-tag>
              <span class="hint">请先在对话中上传附件，由助手填入文件 ID</span>
            </div>
            <template v-else-if="isTableField(form, field)">
              <div class="table-field">
                <div class="table-toolbar">
                  <span class="table-count">共 {{ form.args[field.key].length }} 行</span>
                  <el-button size="small" :icon="Plus" @click="addTableRow(form, field)" />
                </div>
                <el-table :data="form.args[field.key]" size="small" border
                          empty-text="暂无数据，可点击“添加一行”">
                  <el-table-column type="index" label="#" width="46" align="center" />
                  <el-table-column v-for="col in tableColumns(field) || []" :key="col.key"
                                   :label="col.label || col.key" :min-width="tableColumnMinWidth(col)">
                    <template #default="{ row }">
                      <el-select v-if="isEnum(col)" v-model="row[col.key]" size="small" clearable
                                 style="width: 100%">
                        <el-option v-for="opt in col.options || []" :key="String(opt.value)"
                                   :label="opt.label" :value="opt.value" />
                      </el-select>
                      <el-select v-else-if="cellType(col) === 'BOOLEAN'" v-model="row[col.key]" size="small"
                                 style="width: 100%">
                        <el-option label="是" :value="true" />
                        <el-option label="否" :value="false" />
                      </el-select>
                      <el-input-number v-else-if="cellType(col) === 'INTEGER' || cellType(col) === 'NUMBER'"
                                       v-model="row[col.key]" size="small" :controls="false"
                                       style="width: 100%"
                                       :precision="cellType(col) === 'INTEGER' ? 0 : undefined" />
                      <el-date-picker v-else-if="cellType(col) === 'DATE'" v-model="row[col.key]" size="small"
                                      type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                      <el-date-picker v-else-if="cellType(col) === 'DATETIME'" v-model="row[col.key]"
                                      size="small" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
                                      style="width: 100%" />
                      <el-input v-else v-model="row[col.key]" size="small" />
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="70" align="center" fixed="right">
                    <template #default="{ $index }">
                      <el-button link type="danger" size="small"
                                 @click="removeTableRow(form, field, $index)">删除</el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </template>
            <el-input v-else-if="field.type === 'OBJECT' || field.type === 'ARRAY'"
                      type="textarea" :rows="3"
                      :model-value="jsonText(form, field)"
                      @update:model-value="(value: string) => setJsonArg(form, field, value)" />
            <el-input v-else v-model="form.args[field.key]" />
            <div v-if="field.description" class="field-desc">{{ field.description }}</div>
          </el-form-item>
        </el-form>
        <div v-if="!form.fields.length" class="confirm-raw">
          <div class="confirm-raw-tip">该接口未声明入参，将按以下参数原样转发：</div>
          <pre>{{ JSON.stringify(form.args, null, 2) }}</pre>
        </div>
        <div v-else-if="form.unchangedCount" class="confirm-unchanged">
          该接口仅提交以上填写字段，其余 {{ form.unchangedCount }} 个字段保持不变。
        </div>
        <div v-if="form.extraArgs.length && form.fields.length" class="confirm-raw">
          <div class="confirm-raw-tip">以下参数未在接口入参中声明，将原样提交：</div>
          <pre>{{ extraArgsJson(form) }}</pre>
        </div>
      </div>
    </div>
    <template #footer>
      <el-button @click="submitConfirm(false)">取消</el-button>
      <el-button v-if="auth.hasPermission('ai_chat:execute')" type="primary" @click="submitConfirm(true)">确认执行</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import type { AiFieldDef, ChatEvent } from '@/api/ai'
import { rememberedGroupName, toolLabel } from '@/utils/aiTool'
import {
  rememberInterfaceFields,
  rememberedInterfaceFields,
  rememberedInterfaceName
} from '@/utils/aiView'
import auth from '@/js/auth.js'
import type { ConfirmSubmitPayload } from './types'

interface ConfirmForm {
  toolCallId: string
  name: string
  interfaceName?: string
  interfaceCode?: string
  riskLevel?: string
  fields: AiFieldDef[]
  /** 本次实际提交的字段：有值的字段 + 缺失的必填字段 */
  submittedFields: AiFieldDef[]
  /** 未提交、保持原值的字段数 */
  unchangedCount: number
  args: Record<string, any>
  /** 未在接口入参声明、但会原样提交的字段 */
  extraArgs: string[]
  /** 原始 tool input（含 interfaceCode），确认时只替换其中的 args */
  fullInput: Record<string, any>
}

const emit = defineEmits<{ (e: 'submit', payload: ConfirmSubmitPayload): void }>()

const visible = ref(false)
const replyId = ref('')
const confirmForms = ref<ConfirmForm[]>([])

/**
 * 标题轻量展示业务能力组：本次写接口命中已读取能力组的主目标时，
 * 显示“确认执行：组名”；不引入计划协议，也不改变确认表单。
 */
const dialogTitle = computed(() => {
  const names = Array.from(new Set(confirmForms.value
    .map((form) => rememberedGroupName(form.interfaceCode))
    .filter((name): name is string => !!name)))
  return names.length ? `确认执行：${names.join('、')}` : '确认执行'
})

/**
 * 模型/事件里的入参可能是对象、JSON 字符串，或把参数平铺在 input 上。
 * 统一还原为 { input, args }，保证确认表单能展示全部参数。
 */
function normalizeToolInput(raw: any): { input: Record<string, any>; args: Record<string, any> } {
  let input = raw
  if (typeof input === 'string') {
    try {
      input = JSON.parse(input)
    } catch (e) {
      input = {}
    }
  }
  if (!input || typeof input !== 'object' || Array.isArray(input)) input = {}
  let args = input.args
  if (typeof args === 'string') {
    try {
      args = JSON.parse(args)
    } catch (e) {
      args = {}
    }
  }
  if (!args || typeof args !== 'object' || Array.isArray(args)) {
    // 兼容模型把参数平铺在 input 上：除 interfaceCode / args 外的字段都视为入参
    const { interfaceCode, args: invalidArgs, ...rest } = input
    args = rest
  }
  return { input, args: { ...args } }
}

function normalizeFields(raw: any): AiFieldDef[] {
  if (Array.isArray(raw)) return raw
  if (typeof raw === 'string') {
    try {
      const parsed = JSON.parse(raw)
      return Array.isArray(parsed) ? parsed : []
    } catch (e) {
      return []
    }
  }
  return []
}

/** 打开确认弹窗：由流式事件的 confirm.required 或面板交接内容触发 */
function open(event: ChatEvent) {
  replyId.value = event.replyId || ''
  confirmForms.value = (event.toolCalls || []).map((call: any) => {
    const { input, args } = normalizeToolInput(call.input)
    const interfaceCode = typeof input.interfaceCode === 'string' ? input.interfaceCode : ''
    const declared = normalizeFields(call.inputSchema)
    // 事件未带 inputSchema 时用 get_interface_config 的缓存兜底，避免确认表单缺少参数项
    const fields = declared.length ? declared : rememberedInterfaceFields(interfaceCode)
    const interfaceName = call.interfaceName || rememberedInterfaceName(interfaceCode)
    rememberInterfaceFields(interfaceCode, interfaceName, fields)
    const declaredKeys = new Set(fields.map((field) => field.key))
    // 写接口通常只提交变更字段：有值的字段才展示，避免用户误以为空字段是数据缺失
    const submittedFields = fields.filter((field) => field.required
      || Object.prototype.hasOwnProperty.call(args, field.key))
    normalizeTableArgs(submittedFields, args)
    return {
      toolCallId: call.id,
      name: call.name,
      interfaceName,
      interfaceCode,
      riskLevel: call.riskLevel,
      fields,
      submittedFields,
      unchangedCount: fields.length - submittedFields.length,
      args,
      extraArgs: Object.keys(args).filter((key) => !declaredKeys.has(key)),
      fullInput: { ...input, args }
    } as ConfirmForm
  })
  visible.value = true
}

/** 未在接口入参中声明的参数同样会提交，单独列出让用户核对。 */
function extraArgsJson(form: ConfirmForm) {
  const extra: Record<string, any> = {}
  form.extraArgs.forEach((key) => {
    extra[key] = form.args[key]
  })
  return JSON.stringify(extra, null, 2)
}

function submitConfirm(confirmed: boolean) {
  const decisions = confirmForms.value.map((form) => ({
    toolCallId: form.toolCallId,
    name: form.name,
    confirmed,
    args: { ...form.fullInput, args: form.args }
  }))
  const currentReplyId = replyId.value
  visible.value = false
  emit('submit', { confirmed, replyId: currentReplyId, decisions })
}

function onConfirmClosed() {
  confirmForms.value = []
  replyId.value = ''
}

function isEnum(field: AiFieldDef) {
  return field.type === 'ENUM' && !!field.options?.length
}

/** 表格单元格支持编辑的标量类型，其余类型仍退回 JSON 文本编辑 */
const TABLE_CELL_TYPES = new Set([
  '', 'STRING', 'TEXT', 'NUMBER', 'INTEGER', 'DATE', 'DATETIME', 'BOOLEAN', 'ENUM'
])

/**
 * 二维表格字段：ARRAY 的元素声明了完整子字段，且子字段均为可编辑标量时按表格编辑。
 * 子字段来源兼容 items.properties、items 数组与 properties 三种声明方式。
 */
function tableColumns(field: AiFieldDef): AiFieldDef[] | null {
  if (String(field.type || '').toUpperCase() !== 'ARRAY') return null
  const items = field.items
  let properties: any[] | null = null
  if (Array.isArray(items)) {
    properties = items
  } else if (items && typeof items === 'object') {
    const itemType = cellType(items)
    if ((!itemType || itemType === 'OBJECT') && Array.isArray(items.properties)) {
      properties = items.properties
    }
  }
  if (!properties || !properties.length) {
    properties = Array.isArray(field.properties) ? field.properties : null
  }
  if (!properties || !properties.length) return null
  const editable = properties.every((prop: any) => prop && typeof prop.key === 'string' && prop.key
    && TABLE_CELL_TYPES.has(String(prop.type || '').toUpperCase()))
  return editable ? properties : null
}

function cellType(column: AiFieldDef): string {
  return String(column.type || '').toUpperCase()
}

function isTableField(form: ConfirmForm, field: AiFieldDef): boolean {
  return !!tableColumns(field) && Array.isArray(form.args[field.key])
}

function tableColumnMinWidth(column: AiFieldDef): number {
  const type = cellType(column)
  if (type === 'DATETIME') return 200
  if (type === 'DATE') return 160
  if (type === 'NUMBER' || type === 'INTEGER') return 130
  if (type === 'BOOLEAN') return 100
  return 150
}

/** 表格行归一化：对象原样保留（不丢未声明字段），数组按列顺序转对象。 */
function toTableRow(item: any, columns: AiFieldDef[]): Record<string, any> {
  if (item && typeof item === 'object' && !Array.isArray(item)) return { ...item }
  const row: Record<string, any> = {}
  if (Array.isArray(item)) {
    columns.forEach((column, index) => {
      if (item[index] !== undefined) row[column.key] = item[index]
    })
    return row
  }
  if (columns.length && item !== undefined && item !== null) {
    row[columns[0].key] = item
  }
  return row
}

/** 表格字段入参归一化：JSON 字符串解析为数组，缺失的必填表格初始化为空表。 */
function normalizeTableArgs(fields: AiFieldDef[], args: Record<string, any>) {
  fields.forEach((field) => {
    const raw = args[field.key]
    let value = raw
    if (typeof value === 'string') {
      try {
        value = JSON.parse(value)
      } catch (e) {
        value = undefined
      }
    }
    let columns = tableColumns(field)
    // 接口未声明数组元素结构时，按实际数据的字段与类型推断表格列
    if (!columns && Array.isArray(value)) {
      const inferred = inferTableColumns(value)
      if (inferred) {
        field.items = { type: 'OBJECT', properties: inferred }
        columns = inferred
      }
    }
    if (!columns) return
    if (raw === undefined || raw === null || raw === '') {
      if (field.required) args[field.key] = []
      return
    }
    if (!Array.isArray(value)) return
    args[field.key] = value.map((item: any) => toTableRow(item, columns))
  })
}

/** 从数据行推断表格列：仅支持数字、文本、日期等标量列，存在嵌套值时退回 JSON 编辑。 */
function inferTableColumns(rows: any[]): AiFieldDef[] | null {
  if (!rows.length) return null
  if (rows.some((row) => !row || typeof row !== 'object' || Array.isArray(row))) return null
  const keys: string[] = []
  rows.forEach((row) => {
    Object.keys(row).forEach((key) => {
      if (keys.length < 20 && !keys.includes(key)) keys.push(key)
    })
  })
  if (!keys.length) return null
  const columns: AiFieldDef[] = []
  for (const key of keys) {
    const sample = rows.map((row) => row[key])
      .find((item) => item !== null && item !== undefined && item !== '')
    const type = inferCellType(sample)
    if (!type) return null
    columns.push({ key, label: key, type })
  }
  return columns
}

function inferCellType(value: any): string | null {
  if (value === undefined || value === null || value === '') return 'STRING'
  if (typeof value === 'number') return 'NUMBER'
  if (typeof value === 'boolean') return 'BOOLEAN'
  if (typeof value !== 'string') return null
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) return 'DATE'
  if (/^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}(:\d{2})?/.test(value)) return 'DATETIME'
  return 'STRING'
}

function addTableRow(form: ConfirmForm, field: AiFieldDef) {
  const columns = tableColumns(field)
  if (!columns) return
  if (!Array.isArray(form.args[field.key])) form.args[field.key] = []
  const row: Record<string, any> = {}
  columns.forEach((column) => {
    if (column.default !== undefined) row[column.key] = column.default
  })
  form.args[field.key].push(row)
}

function removeTableRow(form: ConfirmForm, field: AiFieldDef, index: number) {
  const rows = form.args[field.key]
  if (Array.isArray(rows)) rows.splice(index, 1)
}

function jsonText(form: ConfirmForm, field: AiFieldDef) {
  const value = form.args[field.key]
  if (value === undefined || value === null) {
    return field.type === 'ARRAY' ? '[]' : '{}'
  }
  if (typeof value === 'string') return value
  try {
    return JSON.stringify(value, null, 2)
  } catch (e) {
    return String(value)
  }
}

function setJsonArg(form: ConfirmForm, field: AiFieldDef, text: string) {
  try {
    form.args[field.key] = JSON.parse(text || (field.type === 'ARRAY' ? '[]' : '{}'))
  } catch (e) {
    // 保留原始文本，交给后端校验并返回明确错误
    form.args[field.key] = text
  }
}

/** 关闭并清空（面板交接前或页面重置时调用） */
function close() {
  visible.value = false
  onConfirmClosed()
}

defineExpose({ open, close })
</script>

<style scoped>
.confirm-body {
  max-height: 62vh;
  overflow-y: auto;
  padding-right: 4px;
}

.confirm-tip {
  color: #8f959e;
  font-size: 12px;
  margin-bottom: 12px;
}

.confirm-section {
  border: 1px solid #eef0f3;
  border-radius: 12px;
  padding: 12px 14px 0;
  margin-bottom: 12px;
}

.confirm-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  margin-bottom: 12px;
}

.confirm-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.confirm-code {
  color: #a4adbe;
  font-size: 12px;
  font-weight: 400;
}

.confirm-unchanged {
  padding: 9px 12px;
  margin-bottom: 12px;
  border-radius: 8px;
  background: #f7f9fd;
  color: #8f959e;
  font-size: 12px;
  line-height: 1.6;
}

.confirm-raw {
  margin-bottom: 12px;
}

.confirm-raw-tip {
  color: #8f959e;
  font-size: 12px;
  margin-bottom: 6px;
}

.confirm-raw pre {
  margin: 0;
  padding: 10px 12px;
  max-height: 240px;
  overflow: auto;
  background: #f7f8fa;
  border-radius: 8px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.field-desc {
  width: 100%;
  font-size: 11px;
  color: #a9aeb8;
  line-height: 1.5;
  margin-top: 2px;
}

.file-field {
  display: flex;
  align-items: center;
  gap: 8px;
}

.file-field .hint {
  color: #a9aeb8;
  font-size: 12px;
}

/* ---------- 二维表格编辑 ---------- */
.table-field {
  width: 100%;
  min-width: 0;
}

.table-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 6px;
}

.table-count {
  color: #8f959e;
  font-size: 12px;
}

.table-field :deep(.el-table) {
  font-size: 12px;
}

.table-field :deep(.el-table .cell) {
  padding: 0 6px;
}

.table-field :deep(.el-table td.el-table__cell) {
  padding: 4px 0;
}

.table-field :deep(.el-table .el-input__wrapper),
.table-field :deep(.el-table .el-select__wrapper) {
  min-height: 24px;
}

.table-field :deep(.el-table .el-date-editor .el-input__wrapper) {
  padding-left: 24px;
}

.confirm-body::-webkit-scrollbar,
.confirm-raw pre::-webkit-scrollbar {
  width: 8px;
  height: 8px;
}

.confirm-body::-webkit-scrollbar-thumb,
.confirm-raw pre::-webkit-scrollbar-thumb {
  background-color: rgba(148, 163, 184, 0.24);
  border: 2px solid transparent;
  background-clip: padding-box;
  border-radius: 8px;
}

.confirm-body::-webkit-scrollbar-thumb:hover,
.confirm-raw pre::-webkit-scrollbar-thumb:hover {
  background-color: rgba(148, 163, 184, 0.45);
}

.confirm-body::-webkit-scrollbar-track,
.confirm-raw pre::-webkit-scrollbar-track {
  background: transparent;
}
</style>
