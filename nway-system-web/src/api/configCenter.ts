/**
 * 配置中心 API
 */
import { get, post, type Result } from './request'

export interface ConfigItem {
  configKey: string
  configName: string
  configGroup: string
  valueType: 'STRING' | 'INT' | 'LONG' | 'BOOLEAN' | 'LIST'
  effectiveValue: string | null
  effectiveSource: 'db' | 'env' | 'default'
  valueConfigured: boolean
  sensitive: boolean
  editable: boolean
  restartRequired: boolean
  remark?: string
  version?: number | null
  overridden: boolean
  modifiedTime?: string | null
}

export interface ConfigSourceInfo {
  type: string
  name: string
  available: boolean
  writable: boolean
}

export interface ConfigSourceStatus {
  source: string
  sourceName: string
  hash: string
  loadedAt: string
  dbAvailable: boolean | null
  warning?: string | null
  loaded: boolean
  sources: ConfigSourceInfo[]
}

export interface ConfigSaveRequest {
  configKey: string
  configValue: string
  version?: number | null
}

export interface ConfigImportResult {
  inserted: number
  updated: number
  skipped: number
  skippedKeys: string[]
}

/** 按分组查询配置项；不传 group 时返回全部配置 */
export function list(group?: string): Promise<Result<ConfigItem[]>> {
  return get('/configCenter/list', group ? { group } : undefined)
}

export function save(request: ConfigSaveRequest): Promise<Result<boolean>> {
  return post('/configCenter/save', request)
}

export function reset(configKey: string): Promise<Result<void>> {
  return post('/configCenter/reset', { configKey })
}

export function importEnv(force = false): Promise<Result<ConfigImportResult>> {
  return post('/configCenter/importEnv', { force })
}

export function reload(): Promise<Result<ConfigSourceStatus>> {
  return post('/configCenter/reload')
}

export function sourceStatus(): Promise<Result<ConfigSourceStatus>> {
  return get('/configCenter/source/status')
}

export function switchSource(source: string): Promise<Result<ConfigSourceStatus>> {
  return post('/configCenter/source/switch', { source })
}
