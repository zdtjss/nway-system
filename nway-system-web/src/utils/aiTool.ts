/**
 * AI 对话工具调用的公共定义与处理。
 * 轻量面板与完整对话页共用工具名称、视图构建与历史工具状态恢复逻辑。
 */
import {
  EXPORT_TOOL,
  buildBatchQueryViews,
  buildExportView,
  buildInvokeView,
  type AiView
} from '@/utils/aiView'

/** 接口检索（新名称）；旧会话仍使用 get_interface_config */
export const SEARCH_TOOL = 'search_interfaces'
export const CONFIG_TOOL = 'get_interface_config'
export const GROUP_TOOL = 'get_interface_group'
export const INVOKE_TOOL = 'invoke_interface'
export const QUERY_TOOL = 'query_interface'
export const QUERY_BATCH_TOOL = 'query_interfaces'
export const EXPORT_QUERY_DATA_TOOL = 'export_query_data'
export const EXPORT_CONVERSATION_TOOL = 'export_conversation'
export const EXPORT_TOOL_RESULT_TOOL = 'export_tool_result'
export const READ_FILE_TOOL = 'read_file'

/** 接口检索工具：新旧名称都并入思考过程，不单独占用工具卡片 */
export const CONFIG_TOOLS = new Set([SEARCH_TOOL, CONFIG_TOOL])
/** 只读查询工具：结果直接展示，不经过模型分析 */
export const QUERY_TOOLS = new Set([QUERY_TOOL, QUERY_BATCH_TOOL])
/** 会返回可下载文件的导出工具 */
export const EXPORT_TOOLS = new Set([
  EXPORT_TOOL,
  EXPORT_QUERY_DATA_TOOL,
  EXPORT_CONVERSATION_TOOL,
  EXPORT_TOOL_RESULT_TOOL
])

export function isConfigTool(name?: string): boolean {
  return !!name && CONFIG_TOOLS.has(name)
}

/** 会返回业务结果的工具：接口调用 / 查询 / 导出 / 能力组说明 */
export function isResultTool(name?: string): boolean {
  return name === INVOKE_TOOL || name === GROUP_TOOL
    || (!!name && QUERY_TOOLS.has(name)) || (!!name && EXPORT_TOOLS.has(name))
}

/** 低置信度检索返回的候选接口：用于前端候选确认卡片 */
export interface AiInterfaceCandidate {
  interfaceCode: string
  name: string
  description?: string
  appCode?: string
  riskLevel?: string
  score?: number
  inputSchema?: any[]
}

export interface AiInterfaceSelection {
  query: string
  candidates: AiInterfaceCandidate[]
}

/**
 * 解析 search_interfaces 的低置信度结果。
 * 仅当后端明确标记 lowConfidence / selectionRequired 时返回候选，避免把正常结果误渲染成选择卡片。
 */
export function parseInterfaceSelection(raw?: string | null): AiInterfaceSelection | null {
  if (!raw) return null
  let data: any
  try {
    data = JSON.parse(raw)
  } catch (e) {
    return null
  }
  if (!data || (data.lowConfidence !== true && data.selectionRequired !== true)) return null
  const list = Array.isArray(data.candidates) ? data.candidates : []
  const candidates = list
    .filter((item: any) => item && typeof item.interfaceCode === 'string' && item.interfaceCode.trim())
    .map((item: any): AiInterfaceCandidate => {
      const code = item.interfaceCode.trim()
      const score = Number(item.score)
      return {
        interfaceCode: code,
        name: typeof item.name === 'string' && item.name.trim() ? item.name.trim() : code,
        description: typeof item.description === 'string' ? item.description : '',
        appCode: typeof item.appCode === 'string' ? item.appCode : '',
        riskLevel: typeof item.riskLevel === 'string' ? item.riskLevel : '',
        score: Number.isFinite(score) ? score : undefined,
        inputSchema: Array.isArray(item.inputSchema) ? item.inputSchema : []
      }
    })
  if (!candidates.length) return null
  return {
    query: typeof data.query === 'string' ? data.query : '',
    candidates
  }
}

/** 用户点选候选后发送的续聊指令：带 interfaceCode，后端提示词据此直接读取该接口。 */
export function buildInterfaceSelectionMessage(candidate: AiInterfaceCandidate, question?: string): string {
  const name = candidate.name || candidate.interfaceCode
  const base = `已选择接口「${name}」（${candidate.interfaceCode}），请直接使用该接口继续处理`
  const query = (question || '').trim()
  return query ? `${base}原问题：${query}` : `${base}上一轮请求。`
}

// ==================== 业务能力组 ====================

/** 组步骤摘要：用于候选卡片展示步骤链路 */
export interface AiGroupStepBrief {
  stepNo?: number
  interfaceCode: string
  name?: string
  role?: string
  write?: boolean
}

/** search_interfaces 返回的业务能力组候选 */
export interface AiGroupCandidate {
  groupCode: string
  name: string
  description?: string
  targetInterfaceCode?: string
  targetInterfaceName?: string
  riskLevel?: string
  stepCount?: number
  writeCount?: number
  score?: number
  steps?: AiGroupStepBrief[]
  matchedExamples?: string[]
}

export interface AiGroupSelection {
  groups: AiGroupCandidate[]
  query: string
}

/**
 * 已检索/已读取的能力组：主目标接口编码 → 组名。
 * 仅用于写操作确认弹窗的轻量标题展示，不参与执行协议。
 */
const groupNameByInterface = new Map<string, string>()

function rememberGroupName(targetInterfaceCode?: string, groupName?: string) {
  const target = (targetInterfaceCode || '').trim()
  const name = (groupName || '').trim()
  if (target && name) groupNameByInterface.set(target, name)
}

/** 写操作确认弹窗：接口为某个已读取能力组的主目标时返回组名 */
export function rememberedGroupName(interfaceCode?: string): string | undefined {
  if (!interfaceCode) return undefined
  return groupNameByInterface.get(interfaceCode)
}

/**
 * 解析 search_interfaces 返回的 groups。
 * 与低置信度候选互不影响：组和接口候选可以同时返回。
 */
export function parseGroupCandidates(raw?: string | null): AiGroupSelection | null {
  if (!raw) return null
  let data: any
  try {
    data = JSON.parse(raw)
  } catch (e) {
    return null
  }
  if (!data || data.error) return null
  const groups = (Array.isArray(data.groups) ? data.groups : [])
    .filter((item: any) => item && typeof item.groupCode === 'string' && item.groupCode.trim())
    .map((item: any): AiGroupCandidate => {
      const score = Number(item.score)
      return {
        groupCode: item.groupCode.trim(),
        name: typeof item.name === 'string' && item.name.trim() ? item.name.trim() : item.groupCode.trim(),
        description: typeof item.description === 'string' ? item.description : '',
        targetInterfaceCode: typeof item.targetInterfaceCode === 'string' ? item.targetInterfaceCode : '',
        targetInterfaceName: typeof item.targetInterfaceName === 'string' ? item.targetInterfaceName : '',
        riskLevel: typeof item.riskLevel === 'string' ? item.riskLevel : '',
        stepCount: Number.isFinite(Number(item.stepCount)) ? Number(item.stepCount) : undefined,
        writeCount: Number.isFinite(Number(item.writeCount)) ? Number(item.writeCount) : 0,
        score: Number.isFinite(score) ? score : undefined,
        steps: Array.isArray(item.steps) ? item.steps : [],
        matchedExamples: Array.isArray(item.matchedExamples) ? item.matchedExamples : []
      }
    })
  if (!groups.length) return null
  groups.forEach((group) => rememberGroupName(group.targetInterfaceCode, group.name))
  return {
    groups,
    query: typeof data.query === 'string' ? data.query : ''
  }
}

/** 用户点选能力组后发送的续聊指令：带 groupCode，后端检索时直接锁定该组。 */
export function buildGroupSelectionMessage(group: AiGroupCandidate, question?: string): string {
  const name = group.name || group.groupCode
  const base = `已选择能力组「${name}」（${group.groupCode}），请直接使用该能力组继续处理`
  const query = (question || '').trim()
  return query ? `${base}原问题：${query}` : `${base}上一轮请求。`
}

/** 历史消息中，后续用户消息已明确选择能力组时，旧组候选卡片不再允许点击。 */
export function markResolvedGroups(messages: Array<{ role?: string; text?: string; groups?: AiGroupCandidate[]; groupResolved?: boolean }>): void {
  messages.forEach((message, index) => {
    if (!message.groups?.length || message.groupResolved) return
    const laterUserTexts = messages.slice(index + 1)
      .filter((item) => item.role === 'user')
      .map((item) => item.text || '')
    if (!laterUserTexts.length) return
    const codes = message.groups.map((group) => group.groupCode)
    message.groupResolved = laterUserTexts.some((text) =>
      text.includes('已选择能力组') || codes.some((code) => code && text.includes(code)))
  })
}

/** get_interface_group 结果渲染为步骤清单，便于用户核对模型将执行的步骤。 */
export function buildGroupViews(result?: string): AiView[] {
  if (!result) return []
  let data: any
  try {
    data = JSON.parse(result)
  } catch (e) {
    return []
  }
  if (!data || data.error || !data.groupCode) return []
  // 组详情已读取：记录主目标对应的组名，写操作确认弹窗据此展示业务能力组标题
  rememberGroupName(typeof data.targetInterfaceCode === 'string' ? data.targetInterfaceCode : '',
    typeof data.name === 'string' ? data.name : data.groupCode)
  const list = (data.steps || []).map((step: any) => {
    const role = step.role === 'TARGET' ? '主目标' : '只读'
    const write = step.riskLevel === 'WRITE' || step.riskLevel === 'HIGH_RISK' ? ' · 提交时确认' : ''
    const unavailable = step.available === false ? ` · 不可用（${step.reason || '无权限'}）` : ''
    const note = step.note ? ` — ${step.note}` : ''
    return {
      text: `${step.stepNo || ''}. ${step.name || step.interfaceCode}（${role}${write}）${note}${unavailable}`,
      kind: 'text' as const
    }
  })
  return [{
    type: 'list',
    title: `能力组：${data.name || data.groupCode}`,
    message: data.description,
    list,
    interfaceCode: data.groupCode,
    interfaceName: data.name
  }]
}

interface CandidateCarrier {
  role?: string
  text?: string
  candidates?: AiInterfaceCandidate[]
  candidateResolved?: boolean
}

/** 历史消息中，后续用户消息已明确选择接口时，旧候选卡片不再允许点击。 */
export function markResolvedCandidates(messages: CandidateCarrier[]): void {
  messages.forEach((message, index) => {
    if (!message.candidates?.length || message.candidateResolved) return
    const laterUserTexts = messages.slice(index + 1)
      .filter((item) => item.role === 'user')
      .map((item) => item.text || '')
    if (!laterUserTexts.length) return
    const codes = message.candidates.map((candidate) => candidate.interfaceCode)
    message.candidateResolved = laterUserTexts.some((text) =>
      text.includes('已选择接口') || codes.some((code) => code && text.includes(code)))
  })
}

/** 工具结果视图：导出工具渲染为文件卡片，批量查询渲染为多个结果卡片，其余按出参结构渲染。 */
export function buildToolView(name?: string, result?: string): AiView | null {
  const views = buildToolViews(name, result)
  return views.length ? views[0] : null
}

/** 工具结果视图列表：批量查询每个结果一个卡片；能力组渲染步骤清单；其余最多一个。 */
export function buildToolViews(name?: string, result?: string): AiView[] {
  if (name === QUERY_BATCH_TOOL) return buildBatchQueryViews(result)
  if (name === GROUP_TOOL) return buildGroupViews(result)
  if (name && EXPORT_TOOLS.has(name)) {
    const view = buildExportView(result)
    return view ? [view] : []
  }
  if (!isResultTool(name)) return []
  const view = buildInvokeView(result)
  return view ? [view] : []
}

/** 工具名称展示文案。 */
export function toolLabel(name?: string): string {
  if (name === SEARCH_TOOL || name === CONFIG_TOOL) return '查询接口配置'
  if (name === GROUP_TOOL) return '读取业务能力组'
  if (name === QUERY_TOOL) return '查询结果'
  if (name === QUERY_BATCH_TOOL) return '批量查询结果'
  if (name === INVOKE_TOOL) return '调用业务接口'
  if (name === EXPORT_QUERY_DATA_TOOL) return '导出业务数据'
  if (name === EXPORT_CONVERSATION_TOOL) return '导出对话记录'
  if (name === EXPORT_TOOL_RESULT_TOOL) return '导出查询结果'
  if (name === EXPORT_TOOL) return '导出分析结果'
  if (name === READ_FILE_TOOL) return '读取附件'
  return name || '工具调用'
}

/** 追加一段文本，空值忽略，多段之间空行分隔。 */
export function appendText(base: string, text?: string | null): string {
  if (!text) return base
  return base ? `${base}\n\n${text}` : text
}

interface HistoryTool {
  status?: string
  result?: string
  view?: any
}

interface HistoryMessage {
  role?: string
  text?: string
  tools?: HistoryTool[]
}

/**
 * 确认执行的写操作，工具结果可能没回填到历史消息里（只有 tool_use 没有 result）。
 * 该轮之后还有助手正文，说明调用已经执行完成，不能因为缺少结果就显示未完成。
 */
export function restoreCompletedTools(messages: HistoryMessage[]): void {
  messages.forEach((message, index) => {
    const tools = message.tools || []
    if (!tools.some((tool) => tool.status === 'interrupted')) return
    let completed = !!(message.text || '').trim()
    for (let i = index + 1; !completed && i < messages.length; i += 1) {
      const next = messages[i]
      if (next.role === 'user') break
      if ((next.text || '').trim()) {
        completed = true
        break
      }
    }
    if (!completed) return
    tools.forEach((tool) => {
      if (tool.status !== 'interrupted') return
      tool.status = 'done'
      // 结果没有随历史落库：说明调用已完成但历史里不含返回数据
      if (!tool.result) {
        tool.view = { type: 'empty', text: '调用已完成，历史记录中未保留返回数据。' }
      }
    })
  })
}

/** 历史列表只展示到分钟，避免长日期挤占标题空间。 */
export function conversationTime(conv: { lastMessageAt?: string; createTime?: string }): string {
  const raw = conv.lastMessageAt || conv.createTime
  return raw ? raw.slice(5, 16) : ''
}
