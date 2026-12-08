import type { AiFileVo } from '@/api/ai'
import type { AiSegment, AiView } from '@/utils/aiView'
import type {
  AiGroupCandidate, AiInterfaceCandidate
} from '@/utils/aiTool'

export interface UiTool {
  id: string
  name: string
  status: 'running' | 'done' | 'error' | 'denied' | 'interrupted'
  result?: string
  /** 调用结果解析成功时的结构化视图，未解析时回退展示原文 */
  view?: AiView | null
  /** 批量查询等场景的多结果视图；为空时回退 view */
  views?: AiView[]
}

export interface UiMessage {
  id: string
  role: 'user' | 'assistant'
  text: string
  thinking: string
  tools: UiTool[]
  /** 正文按文本/视图/待完成视图拆分后的分段 */
  segments: AiSegment[]
  attachments?: AiFileVo[]
  streaming?: boolean
  error?: string
  /** 模型因单次输出上限被截断，正文可能不完整 */
  truncated?: boolean
  /** 低置信度检索返回的候选接口，用于确定性确认卡片 */
  candidates?: AiInterfaceCandidate[]
  /** 候选卡片对应的用户原始问题，点选后用于续聊 */
  candidateQuery?: string
  /** 用户已选择的接口编码 */
  selectedCandidateCode?: string
  /** 历史消息中已通过后续用户消息完成选择 */
  candidateResolved?: boolean
  /** 业务能力组候选 */
  groups?: AiGroupCandidate[]
  /** 组候选对应的用户原始问题，点选后用于续聊 */
  groupQuery?: string
  /** 用户已选择的能力组编码 */
  selectedGroupCode?: string
  /** 历史消息中已通过后续用户消息完成组选择 */
  groupResolved?: boolean
}

export interface PromptDraft {
  id: string
  name: string
  content: string
}

export interface ConfirmSubmitPayload {
  confirmed: boolean
  replyId: string
  decisions: Array<{ toolCallId: string; name: string; confirmed: boolean; args: Record<string, any> }>
}
