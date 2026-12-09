import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import type { AdministrativeResult } from './reports'

export default function AdminActionForm({ path, version, previousActionId, label, token, maxLength = 1000, onAuthFailure, onComplete, onCancel, onRefresh }: {
  path: string; version: number; previousActionId?: number; label: string; token: string; maxLength?: number
  onAuthFailure: (failure: ApiError) => void; onComplete: (result: AdministrativeResult) => void
  onCancel: () => void; onRefresh: () => void
}) {
  const reasonId = useId()
  const [reason, setReason] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => request.current?.abort(), [])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (request.current || !reason.trim() || error?.status === 409) return
    const controller = new AbortController()
    request.current = controller
    setPending(true)
    setError(null)
    try {
      const result = await api<AdministrativeResult>(path, { method: 'POST', token, signal: controller.signal,
        body: { reason: reason.trim(), version, ...(previousActionId === undefined ? {} : { previousActionId }) } })
      if (!controller.signal.aborted) onComplete(result)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '처리 요청을 완료하지 못했습니다.')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    } finally {
      request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <form className="report-form admin-action-form" onSubmit={submit}>
    <label htmlFor={reasonId}>{label} 사유</label>
    <textarea id={reasonId} rows={3} maxLength={maxLength} required value={reason} disabled={pending}
      onChange={event => setReason(event.target.value)} />
    {error && <p className="error" role="alert">{error.message}</p>}
    {error?.status === 409 && <button className="text-button" type="button" onClick={onRefresh}>현재 상태 새로고침</button>}
    <div className="comment-actions">
      <button className="filter-button" type="submit" disabled={pending || !reason.trim() || error?.status === 409}>
        {pending ? '저장 중…' : `${label} 저장`}
      </button>
      <button className="text-button" type="button" disabled={pending} onClick={onCancel}>취소</button>
    </div>
  </form>
}
