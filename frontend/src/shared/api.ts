export type User = { id: number; email: string; role: 'USER' | 'ADMIN'; status: 'ACTIVE' | 'SUSPENDED'; createdAt: string }
export type Session = { accessToken: string; tokenType: 'Bearer'; expiresAt: string; user: User }
export type Suspension = { reason: string; suspendedAt: string | null }
export type PageResponse<T> = { items: T[]; page: number; size: number; totalElements: number; totalPages: number }

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function readFields(value: unknown): Record<string, string> {
  if (!isRecord(value)) return {}
  return Object.fromEntries(Object.entries(value).filter((entry): entry is [string, string] => typeof entry[1] === 'string'))
}

function readSuspension(value: unknown): Suspension | undefined {
  if (!isRecord(value) || typeof value.reason !== 'string') return undefined
  if (value.suspendedAt !== null && typeof value.suspendedAt !== 'string') return undefined
  return { reason: value.reason, suspendedAt: value.suspendedAt }
}

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fields: Record<string, string> = {}, public suspension?: Suspension) {
    super(message)
    this.name = 'ApiError'
  }
}

export function isAuthFailure(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 401 || error.code === 'ACCOUNT_SUSPENDED')
}

function getErrorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message.trim() ? error.message : fallback
}

export function toApiError(error: unknown, fallback: string): ApiError {
  return error instanceof ApiError ? error : new ApiError(0, 'REQUEST_FAILED', getErrorMessage(error, fallback))
}

export async function api<T>(path: string, options: { method?: string; body?: unknown; token?: string; signal?: AbortSignal } = {}): Promise<T> {
  let response: Response
  try {
    response = await fetch(`/api${path}`, {
      method: options.method ?? 'GET',
      headers: { ...(options.body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...(options.token ? { Authorization: `Bearer ${options.token}` } : {}) },
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: options.signal,
      credentials: 'omit',
      cache: 'no-store',
    })
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') throw error
    throw new ApiError(0, 'NETWORK_ERROR', '서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.')
  }
  if (response.status === 204) return undefined as T
  const contentType = typeof response.headers?.get === 'function' ? response.headers.get('content-type') : null
  const isJson = contentType === null || /(?:application\/json|\+json)(?:\s*;|$)/i.test(contentType)
  let body: unknown = null
  if (isJson) {
    try { body = await response.json() }
    catch {
      if (response.ok) throw new ApiError(response.status, 'INVALID_RESPONSE', '서버 응답을 읽을 수 없습니다.')
    }
  }
  if (!response.ok) {
    const payload = isRecord(body) ? body : null
    const code = typeof payload?.code === 'string' ? payload.code : 'REQUEST_FAILED'
    const message = typeof payload?.message === 'string' ? payload.message : `요청을 처리하지 못했습니다. (HTTP ${response.status})`
    throw new ApiError(response.status, code, message, readFields(payload?.fields), readSuspension(payload?.suspension))
  }
  if (!isJson) throw new ApiError(response.status, 'INVALID_RESPONSE', '서버가 JSON 형식이 아닌 응답을 반환했습니다.')
  return body as T
}
