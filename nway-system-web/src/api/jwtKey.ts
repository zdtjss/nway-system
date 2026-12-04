/**
 * JWT 密钥管理 API
 */
import { get, post, type Result } from './request'

export type JwtKeyScope = 'USER' | 'OPEN'

export interface JwtKeyInfo {
  kid: string
  alg: string
  status: 'PREPARED' | 'ACTIVE' | 'PREVIOUS' | 'RETIRED'
  activateAt?: string | null
  retireAt?: string | null
  createdTime?: string | null
}

export interface JwtKeyStatus {
  scope: JwtKeyScope
  version: number
  activeKid?: string | null
  preparedKid?: string | null
  previousKid?: string | null
  keys: JwtKeyInfo[]
}

export function jwtKeyStatus(scope: JwtKeyScope = 'USER'): Promise<Result<JwtKeyStatus>> {
  return get('/security/jwt/keys/status', { scope })
}

export function prepareKey(scope: JwtKeyScope, alg: string): Promise<Result<JwtKeyStatus>> {
  return post('/security/jwt/keys/prepare', { scope, alg })
}

export function activateKey(scope: JwtKeyScope, kid: string, force = false): Promise<Result<JwtKeyStatus>> {
  return post('/security/jwt/keys/activate', { scope, kid, force })
}

export function retireKey(scope: JwtKeyScope, kid: string): Promise<Result<JwtKeyStatus>> {
  return post('/security/jwt/keys/retire', { scope, kid })
}

export function emergencyRotate(scope: JwtKeyScope, alg: string): Promise<Result<JwtKeyStatus>> {
  return post('/security/jwt/keys/emergency-rotate', { scope, alg })
}

export function rollbackKey(scope: JwtKeyScope, kid: string): Promise<Result<JwtKeyStatus>> {
  return post('/security/jwt/keys/rollback', { scope, kid })
}
