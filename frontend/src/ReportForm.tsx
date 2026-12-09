import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import { reasonLabels, targetLabels } from './reports'
import type { Report, ReportReason, TargetType } from './reports'

export default function ReportForm({ id, token, onAuthFailure, targetType = 'ARTICLE', evidenceCommentId }: {
  id: number; token?: string; onAuthFailure: (error: ApiError) => void; targetType?: TargetType; evidenceCommentId?: number
}) {
  const formId = useId()
  const label = `${targetLabels[targetType]} 신고`
  const [open, setOpen] = useState(false)
  const [reasonCode, setReasonCode] = useState<ReportReason | ''>('')
  const [description, setDescription] = useState('')
  const [sent, setSent] = useState(false)
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => request.current?.abort(), [])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!token || !reasonCode || request.current) return
    const controller = new AbortController()
    request.current = controller
    setPending(true)
    setError('')
    try {
      await api<Report>('/reports', { method: 'POST', token, signal: controller.signal,
        body: { targetType, targetId: id, reasonCode, description: description.trim() || null,
          ...(evidenceCommentId === undefined ? {} : { evidenceCommentId }) } })
      if (!controller.signal.aborted) setSent(true)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '신고를 접수하지 못했습니다.')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure.message)
    } finally {
      request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className={targetType === 'ARTICLE' ? 'article-report' : 'comment-report'} aria-label={label}>
    {!token ? <a className="text-button" href="#/login">로그인 후 신고</a> : sent ? <>
      <p role="status" className="notice">신고가 접수되었습니다.</p>
      <a className="text-button" href="#/my-reports">내 신고 확인</a>
    </> : <>
      <button type="button" className="filter-button" aria-expanded={open} onClick={() => setOpen(!open)} disabled={pending}>{label}</button>
      {open && <form className="report-form" onSubmit={submit}>
        {targetType === 'USER' && <p className="field-help">이 댓글의 원문을 사용자 신고 근거로 저장합니다.</p>}
        <label htmlFor={`${formId}-reason`}>신고 사유</label>
        <select id={`${formId}-reason`} required value={reasonCode} onChange={event => setReasonCode(event.target.value as ReportReason)} disabled={pending}>
          <option value="">선택해 주세요</option>
          {Object.entries(reasonLabels).filter(([code]) => targetType === 'ARTICLE' || code !== 'WRONG_GAME')
            .map(([code, label]) => <option key={code} value={code}>{label}</option>)}
        </select>
        <label htmlFor={`${formId}-description`}>상세 내용 (선택)</label>
        <textarea id={`${formId}-description`} maxLength={1000} rows={3} value={description} onChange={event => setDescription(event.target.value)} disabled={pending} />
        {error && <p role="alert" className="error">{error}</p>}
        <button type="submit" className="filter-button" disabled={pending}>{pending ? '접수 중…' : '신고 접수'}</button>
      </form>}
    </>}
  </section>
}
