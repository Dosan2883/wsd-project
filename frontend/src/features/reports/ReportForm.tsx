import { useEffect, useId, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { reasonLabels } from '../../shared/reports'
import type { Report, ReportReason, TargetType } from '../../shared/reports'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { IconButton, IconLink } from '../../shared/components/IconAction'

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
  const request = useAbortableAction()

  useEffect(() => request.cancel, [id, token, targetType, evidenceCommentId, request.cancel])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!token || !reasonCode) return
    const controller = request.start()
    if (!controller) return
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
      request.finish(controller)
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className={targetType === 'ARTICLE' ? 'article-report' : 'comment-report'} aria-label={label}>
    {!token ? <a className="text-button" href="#/login">{t('reportLogin')}</a> : sent ? <>
      <p role="status" className="notice">{t('reportSent')}</p>
      <IconLink icon="flag" label={t('reportViewMine')} href="#/my-reports" />
    </> : <>
      <IconButton className={targetType === 'ARTICLE' ? 'filter-button' : 'text-button'}
        icon={targetType === 'USER' ? 'userX' : 'flag'} label={label} aria-expanded={open}
        onClick={() => setOpen(!open)} disabled={pending} />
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
        <IconButton type="submit" icon="send" busy={pending} label={t(pending ? 'reportSending' : 'reportSend')} disabled={pending} />
      </form>}
    </>}
  </section>
}
