import { useEffect, useId, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import type { AdministrativeResult } from '../../shared/reports'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { IconButton } from '../../shared/components/IconAction'

export default function AdminActionForm({ path, version, previousActionId, label, token, maxLength = 1000, onAuthFailure, onComplete, onCancel, onRefresh }: {
  path: string; version: number; previousActionId?: number; label: string; token: string; maxLength?: number
  onAuthFailure: (failure: ApiError) => void; onComplete: (result: AdministrativeResult) => void
  onCancel: () => void; onRefresh: () => void
}) {
  const { t, showError } = useLocale()
  const reasonId = useId()
  const [reason, setReason] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const request = useAbortableAction()

  useEffect(() => request.cancel, [request.cancel])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!reason.trim() || error?.status === 409) return
    const controller = request.start()
    if (!controller) return
    setPending(true)
    setError(null)
    try {
      const result = await api<AdministrativeResult>(path, { method: 'POST', token, signal: controller.signal,
        body: { reason: reason.trim(), version, ...(previousActionId === undefined ? {} : { previousActionId }) } })
      if (!controller.signal.aborted) onComplete(result)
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

  return <form className="report-form admin-action-form" onSubmit={submit}>
    <label htmlFor={reasonId}>{t('adminActionReason', { label })}</label>
    <textarea id={reasonId} rows={3} maxLength={maxLength} required value={reason} disabled={pending}
      onChange={event => setReason(event.target.value)} />
    {error && <p className="error" role="alert">{showError(error, 'adminSaveFailure')}</p>}
    {error?.status === 409 && <IconButton className="text-button" icon="refresh" label={t('adminRefreshState')} onClick={onRefresh} />}
    <div className="comment-actions">
      <IconButton icon="check" busy={pending} type="submit" label={pending ? t('adminSaving') : t('adminActionSave', { label })}
        disabled={pending || !reason.trim() || error?.status === 409} />
      <IconButton className="text-button" icon="close" label={t('adminCancel')} disabled={pending} onClick={onCancel} />
    </div>
  </form>
}
