import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import type { Game } from '../../shared/articles'
import { localizedGameName } from '../../shared/articles'
import { actionLabels, commentStatuses, reasonLabels, statusLabels, targetLabels, userStatuses } from '../../shared/reports'
import type { ActionKind, ModerationAction, Report, ReportDetail, UserSnapshot } from '../../shared/reports'
import AdminActionForm from '../admin/AdminActionForm'
import Pagination from '../../shared/components/Pagination'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { IconButton } from '../../shared/components/IconAction'

export type Access = { token: string; onAuthFailure: (failure: ApiError) => void }

export function useReportData<T>(path: string | null, { token, onAuthFailure }: Access) {
  const [result, setResult] = useState<{ path: string; data?: T; error?: ApiError } | null>(null)
  const [refresh, setRefresh] = useState(0)
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    api<T>(path, { token, signal: controller.signal }).then(data => {
      if (!controller.signal.aborted) setResult({ path, data })
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setResult({ path, error: failure })
    })
    return () => controller.abort()
  }, [path, token, onAuthFailure, refresh])

  function reload() { setResult(null); setRefresh(value => value + 1) }
  return { ...(result && result.path === path ? result : null), reload }
}

export function LoadNotice({ error, reload }: { error?: ApiError; reload: () => void }) {
  const { t, showError } = useLocale()
  return error ? <div className="news-state">
    <p className="error" role="alert">{showError(error, 'adminReportLoadError')}</p>
    <IconButton icon="refresh" label={t('adminRetry')} onClick={reload} />
  </div> : <p className="news-state news-loading" role="status"><span className="news-spinner" aria-hidden="true" />{t('adminReportLoading')}</p>
}

export function Pages({ page, totalPages, go }: { page: number; totalPages: number; go: (page: number) => void }) {
  const { t, formatNumber } = useLocale()
  if (page === 0 && totalPages <= 1) return null
  return <Pagination page={page} totalPages={totalPages} label={t('adminReportPages')} onPageChange={go}
    pageLabel={current => t('adminPage', { page: formatNumber(current + 1) })} />
}

export function ReportEntry({ report, count, onOpen }: { report: Report; count?: number; onOpen?: () => void }) {
  const { t, formatDateTime, formatNumber } = useLocale()
  const title = report.targetType === 'ARTICLE' ? report.targetSnapshot.title
    : t('adminTargetId', { target: t(targetLabels[report.targetType]), id: report.targetId })
  return <li className="report-entry">
    <div className="report-badges">
      <span className={`report-badge ${report.status.toLowerCase()}`}>{t(statusLabels[report.status])}</span>
      {count !== undefined && <span className="report-badge">{t(count === 1 ? 'adminReportSingleCount' : 'adminReportCount', { count: formatNumber(count) })}</span>}
    </div>
    <h2>{onOpen ? <button className="report-title-button" type="button" onClick={onOpen}>{title}</button> : title}</h2>
    <p>{t(reasonLabels[report.reasonCode])} · <time dateTime={report.createdAt}>{formatDateTime(report.createdAt)}</time></p>
    {report.resolutionNote && <p className="report-text">{t('adminDecisionReasonText', { reason: report.resolutionNote })}</p>}
  </li>
}

function TargetComparison({ heading, state }: { heading: string; state: ReportDetail['current'] | UserSnapshot }) {
  const { t } = useLocale()
  return <section className="report-state">
    <h2>{heading}</h2>
    {'title' in state ? <>
      <h3>{state.title}</h3>
      <p>{state.gameName ?? t('adminUnclassified')} · {t(state.status === 'PUBLISHED' ? 'adminPublic' : 'adminHidden')}</p>
      <p className="report-text">{state.excerpt}</p>
    </> : 'evidence' in state ? <>
      <p>{t('adminTargetId', { target: t('adminTargetUser'), id: state.user.id })} · {t(userStatuses[state.user.status])}</p>
      <h3>{t('adminEvidenceComment', { id: state.evidence.id })}</h3>
      <p className="report-text">{state.evidence.body}</p>
    </> : 'body' in state ? <>
      <p>{t('adminTargetId', { target: t('adminTargetComment'), id: state.id })} · {t(commentStatuses[state.status])}</p>
      {state.status !== 'DELETED' && <p className="report-text">{state.body}</p>}
    </> : <>
      <p>{t('adminTargetId', { target: t('adminTargetUser'), id: state.id })} · {t(userStatuses[state.status])}</p>
      {state.suspensionReason && <p className="report-text">{t('adminSuspensionReason', { reason: state.suspensionReason })}</p>}
    </>}
  </section>
}

export function ReportDetailScreen({ id, goBack, ...access }: Access & { id: number; goBack: () => void }) {
  const { t } = useLocale()
  const { data, error, reload } = useReportData<ReportDetail>(`/admin/reports/${id}`, access)
  const [updated, setUpdated] = useState<ReportDetail | null>(null)
  useEffect(() => setUpdated(null), [id])
  const detail = updated ?? data
  return <main className="news-layout report-layout">
    <div className="page-toolbar">
      <IconButton className="text-button back-to-list" icon="arrowLeft" label={t('adminBackToReports')} onClick={goBack} />
    </div>
    <h1>{t('adminReportDetail')}</h1>
    {!detail ? <LoadNotice error={error} reload={reload} /> : <>
      <ul className="report-list"><ReportEntry report={detail.report} count={detail.reportCount} /></ul>
      {detail.report.description && <p className="report-text report-description">{detail.report.description}</p>}
      <div className="report-comparison">
        <TargetComparison heading={t('adminTargetAtReport', { target: t(targetLabels[detail.report.targetType]) })} state={detail.report.targetSnapshot} />
        <TargetComparison heading={t('adminCurrentTarget', { target: t(targetLabels[detail.report.targetType]) })} state={detail.current} />
      </div>
      {updated && <p className="notice" role="status">{t('adminReportSaved')}</p>}
      {detail.report.status === 'OPEN' && <ModerationForm detail={detail} {...access} onComplete={setUpdated} onRefresh={reload} />}
    </>}
  </main>
}

function ModerationForm({ detail, token, onAuthFailure, onComplete, onRefresh }: Access & {
  detail: ReportDetail; onComplete: (detail: ReportDetail) => void; onRefresh: () => void
}) {
  const { locale, t, formatNumber, showError } = useLocale()
  const [action, setAction] = useState<ActionKind | ''>('')
  const [gameId, setGameId] = useState('')
  const [reason, setReason] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const request = useAbortableAction()
  const isReclassification = action === 'RECLASSIFY_ARTICLE'
  const limit = action === 'SUSPEND_USER' ? 500 : 1000
  const selections: ActionKind[] = ['DISMISS']
  if (detail.report.targetType === 'ARTICLE' && detail.current.status === 'PUBLISHED') selections.unshift('HIDE_ARTICLE', 'RECLASSIFY_ARTICLE')
  if (detail.report.targetType === 'COMMENT' && detail.current.status === 'ACTIVE') selections.unshift('HIDE_COMMENT')
  if (detail.report.targetType === 'USER' && detail.current.status === 'ACTIVE') selections.unshift('SUSPEND_USER')
  const currentGameId = 'gameId' in detail.current ? detail.current.gameId : null
  const games = useReportData<Game[]>(isReclassification ? '/games' : null, { token, onAuthFailure })
  useEffect(() => request.cancel, [request.cancel])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!action || !reason.trim() || reason.length > limit || (isReclassification && !gameId)) return
    const controller = request.start()
    if (!controller) return
    setError(null)
    setPending(true)
    const dismissal = action === 'DISMISS'
    const targetVersion = detail.report.targetType === 'ARTICLE'
      ? { articleVersion: detail.current.version } : { targetVersion: detail.current.version }
    const versions = { reason: reason.trim(), reportVersion: detail.report.version, ...targetVersion }
    try {
      const result = await api<ReportDetail>(`/admin/reports/${detail.report.id}/${dismissal ? 'dismiss' : 'resolve'}`, {
        method: 'POST', token, signal: controller.signal,
        body: dismissal ? versions : { ...versions, action, ...(isReclassification ? { gameId: Number(gameId) } : {}) },
      })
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

  return <form className="report-form report-decision" onSubmit={submit}>
    <label htmlFor="moderation-action">{t('adminModerationAction')}</label>
    <select id="moderation-action" required value={action} disabled={pending} onChange={event => { setAction(event.target.value as ActionKind); setGameId('') }}>
      <option value="">{t('adminSelectAction')}</option>
      {selections.map(value => <option key={value} value={value}>{t(actionLabels[value])}</option>)}
    </select>
    {isReclassification && <>
      <label htmlFor="moderation-game">{t('adminCorrectGame')}</label>
      <select id="moderation-game" required value={gameId} disabled={pending || !games.data} onChange={event => setGameId(event.target.value)}>
        <option value="">{t(games.data ? 'adminSelectGame' : 'adminGamesLoading')}</option>
        {games.data?.filter(game => game.id !== currentGameId).map(game => <option key={game.id} value={game.id}>{localizedGameName(game, locale)}</option>)}
      </select>
      {games.error && <LoadNotice error={games.error} reload={games.reload} />}
    </>}
    <label htmlFor="moderation-reason">{t('adminDecisionReason')}</label>
    <textarea id="moderation-reason" rows={3} maxLength={limit} required value={reason} disabled={pending} onChange={event => setReason(event.target.value)} />
    {reason.length > limit && <p className="field-help">{t('adminReasonLimit', { limit: formatNumber(limit) })}</p>}
    {error && <p className="error" role="alert">{showError(error, 'adminModerationError')}</p>}
    {error?.status === 409 && <IconButton className="text-button" icon="refresh" label={t('adminRefreshDetail')} onClick={onRefresh} />}
    <IconButton icon="check" busy={pending} type="submit" label={t(pending ? 'adminSaving' : 'adminSaveDecision')}
      disabled={pending || !action || !reason.trim() || reason.length > limit || error?.status === 409 || (isReclassification && !gameId)} />
  </form>
}

function actionState(entry: ModerationAction, side: 'beforeState' | 'afterState') {
  const state = entry[side]
  if (state.article) return state.article.status === 'PUBLISHED' ? 'adminPublic' : 'adminHidden'
  if (state.comment) return commentStatuses[state.comment.status]
  if (state.user) return userStatuses[state.user.status]
  return 'adminNoState'
}

export function RestoreAction({ entry, onComplete, onRefresh, ...access }: Access & {
  entry: ModerationAction; onComplete: () => void; onRefresh: () => void
}) {
  const { t } = useLocale()
  const [open, setOpen] = useState(false)
  const state = entry.afterState
  let target: { resource: string; version: number; label: string } | null = null
  if (entry.action === 'HIDE_ARTICLE' && state.article?.status === 'HIDDEN') {
    target = { resource: 'articles', version: state.article.version, label: t('adminRestoreArticle') }
  }
  if (entry.action === 'HIDE_COMMENT' && state.comment?.status === 'HIDDEN') {
    target = { resource: 'comments', version: state.comment.version, label: t('adminRestoreComment') }
  }
  if (entry.action === 'SUSPEND_USER' && state.user?.status === 'SUSPENDED') {
    target = { resource: 'users', version: state.user.version, label: t('adminUserRestore') }
  }
  if (!target) return null
  return open ? <AdminActionForm {...access} path={`/admin/${target.resource}/${entry.targetId}/restore`}
    version={target.version} previousActionId={entry.id} label={target.label} onComplete={onComplete}
    onCancel={() => setOpen(false)} onRefresh={onRefresh} />
    : <IconButton icon="undo" label={target.label} onClick={() => setOpen(true)} />
}

export function ActionStateText({ entry }: { entry: ModerationAction }) {
  const { t } = useLocale()
  return <>{t(actionState(entry, 'beforeState'))} → {t(actionState(entry, 'afterState'))}</>
}
