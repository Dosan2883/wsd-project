import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import { useLocale } from './i18n/LocaleContext'
import { reasonLabels } from './reports'
import type { Report, ReportReason, TargetType } from './reports'

const formLabels = { ARTICLE: 'reportArticle', COMMENT: 'reportComment', USER: 'reportUser' } as const

export default function ReportForm({ id, token, onAuthFailure, targetType = 'ARTICLE', evidenceCommentId }: {
  id: number; token?: string; onAuthFailure: (error: ApiError) => void; targetType?: TargetType; evidenceCommentId?: number
}) {
  const { t, showError } = useLocale()
  const formId = useId()
  const label = t(formLabels[targetType])
  const [open, setOpen] = useState(false)
  const [reasonCode, setReasonCode] = useState<ReportReason | ''>('')
  const [description, setDescription] = useState('')
  const [sent, setSent] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [pending, setPending] = useState(false)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => {
    request.current?.abort()
    request.current = null
  }, [id, token, targetType, evidenceCommentId])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!token || !reasonCode || request.current) return
    const controller = new AbortController()
    request.current = controller
    setPending(true)
    setError(null)
    try {
      await api<Report>('/reports', { method: 'POST', token, signal: controller.signal,
        body: { targetType, targetId: id, reasonCode, description: description.trim() || null,
          ...(evidenceCommentId === undefined ? {} : { evidenceCommentId }) } })
      if (!controller.signal.aborted) setSent(true)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    } finally {
      request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className={targetType === 'ARTICLE' ? 'article-report' : 'comment-report'} aria-label={label}>
    {!token ? <a className="text-button" href="#/login">{t('reportLogin')}</a> : sent ? <>
      <p role="status" className="notice">{t('reportSent')}</p>
      <a className="text-button" href="#/my-reports">{t('reportViewMine')}</a>
    </> : <>
      <button type="button" className="filter-button" aria-expanded={open} onClick={() => setOpen(!open)} disabled={pending}>{label}</button>
      {open && <form className="report-form" onSubmit={submit}>
        {targetType === 'USER' && <p className="field-help">{t('reportEvidenceHint')}</p>}
        <label htmlFor={`${formId}-reason`}>{t('reportReason')}</label>
        <select id={`${formId}-reason`} required value={reasonCode} onChange={event => setReasonCode(event.target.value as ReportReason)} disabled={pending}>
          <option value="">{t('reportSelectReason')}</option>
          {Object.entries(reasonLabels).filter(([code]) => targetType === 'ARTICLE' || code !== 'WRONG_GAME')
            .map(([code, label]) => <option key={code} value={code}>{t(label)}</option>)}
        </select>
        <label htmlFor={`${formId}-description`}>{t('reportDescription')}</label>
        <textarea id={`${formId}-description`} maxLength={1000} rows={3} value={description} onChange={event => setDescription(event.target.value)} disabled={pending} />
        {error && <p role="alert" className="error">{showError(error, 'reportSendError')}</p>}
        <button type="submit" className="filter-button" disabled={pending}>{t(pending ? 'reportSending' : 'reportSend')}</button>
      </form>}
    </>}
  </section>
}
