import { useCallback, useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import IgdbSyncPanel from './IgdbSyncPanel'
import PriceSyncPanel from './PriceSyncPanel'
import type { PageResponse } from '../../shared/api'
import Pagination from '../../shared/components/Pagination'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'

export type IngestionRun = {
  id: number; source: string; trigger: 'MANUAL' | 'SCHEDULED'; status: 'RUNNING' | 'SUCCESS' | 'PARTIAL' | 'FAILED'
  startedAt: string; finishedAt: string | null; fetchedCount: number; savedCount: number; duplicateCount: number
  failedCount: number; errorSummary: string | null
}
type RunPage = PageResponse<IngestionRun> & { enabled?: boolean; schedulingEnabled?: boolean; intervalMs?: number }
const labels = { RUNNING: 'ingestionRunning', SUCCESS: 'ingestionSuccess', PARTIAL: 'ingestionPartial', FAILED: 'ingestionFailed' } as const
const tableHeadings = ['ingestionRun', 'ingestionTime', 'ingestionTrigger', 'ingestionStatus', 'ingestionFetched',
  'ingestionSaved', 'ingestionDuplicate', 'ingestionFailed', 'ingestionErrorSummary'] as const

export default function IngestionPanel({ token, onAuthFailure }: { token: string; onAuthFailure: (error: ApiError) => void }) {
  const { t, showError, formatDateTime, formatNumber, timeZoneLabel } = useLocale()
  const [page, setPage] = useState(0)
  const [history, setHistory] = useState<RunPage | null>(null)
  const [loading, setLoading] = useState(true)
  const [collecting, setCollecting] = useState(false)
  const [error, setError] = useState<{ failure: ApiError; fallback: 'ingestionHistoryError' | 'ingestionStartError' } | null>(null)
  const [result, setResult] = useState<IngestionRun | null>(null)
  const readRequest = useAbortableAction()
  const writeRequest = useAbortableAction()
  const hasActiveRunning = !!history?.items.some(run => {
    const startedAt = Date.parse(run.startedAt)
    return run.status === 'RUNNING' && Number.isFinite(startedAt) && Date.now() - startedAt < 600000
  })

  const load = useCallback(async (targetPage: number, background = false) => {
    readRequest.cancel()
    const controller = readRequest.start()
    if (!controller) return
    if (!background) { setLoading(true); setError(null) }
    try {
      const rows = await api<RunPage>(`/admin/ingestions?page=${targetPage}&size=10`, { token, signal: controller.signal })
      if (!controller.signal.aborted) setHistory(rows)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (!background) setHistory(null)
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else if (!background) setError({ failure, fallback: 'ingestionHistoryError' })
    } finally {
      readRequest.finish(controller)
      if (!controller.signal.aborted && !background) setLoading(false)
    }
  }, [token, onAuthFailure, readRequest.cancel, readRequest.finish, readRequest.start])

  useEffect(() => { void load(page); return readRequest.cancel }, [page, load, readRequest.cancel])
  useEffect(() => {
    if (!collecting && !hasActiveRunning) return
    const timer = window.setInterval(() => { void load(page, true) }, 5000)
    return () => window.clearInterval(timer)
  }, [collecting, hasActiveRunning, load, page])

  async function collect() {
    if (collecting) return
    const controller = writeRequest.start()
    if (!controller) return
    setCollecting(true); setError(null); setResult(null)
    try {
      const completed = await api<IngestionRun>('/admin/ingestions', { method: 'POST', token, signal: controller.signal })
      if (controller.signal.aborted) return
      setResult(completed)
      if (page === 0) await load(0)
      else setPage(0)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else {
        if (failure.status === 409) await load(page)
        if (!controller.signal.aborted) setError({ failure, fallback: 'ingestionStartError' })
      }
    } finally {
      writeRequest.finish(controller)
      if (!controller.signal.aborted) setCollecting(false)
    }
  }

  const running = collecting || hasActiveRunning
  const intervalMinutes = Math.round((history?.intervalMs ?? 1800000) / 60000)
  return <main className="news-layout">
    <div className="news-heading"><div><span className="eyebrow">{t('ingestionEyebrow')}</span><h1>{t('ingestionTitle')}</h1><p>{t('ingestionIntro')}</p></div></div>
    <div className="ingestion-controls">
      <div><h2>{t('ingestionControls')}</h2><p>{history?.schedulingEnabled === false ? t('ingestionScheduleOff')
        : t('ingestionInterval', { minutes: formatNumber(intervalMinutes) })} {t('ingestionStartHint')}</p></div>
      <button type="button" className="primary-button ingestion-start" disabled={running || history?.enabled === false} onClick={() => { void collect() }}>
        {t(history?.enabled === false ? 'ingestionDisabled' : running ? 'ingestionPending' : 'ingestionStart')}
      </button>
    </div>
    {error && <p className="error" role="alert">{showError(error.failure, error.fallback)}</p>}
    {result && <p className="notice" role="status">{t('ingestionResult', {
      status: t(labels[result.status]), fetched: formatNumber(result.fetchedCount), saved: formatNumber(result.savedCount),
      duplicate: formatNumber(result.duplicateCount), failed: formatNumber(result.failedCount),
    })}</p>}
    <div className="list-summary"><h2>{t('ingestionRunHistory')} <span>{formatNumber(history?.totalElements ?? 0)}</span></h2>
      <button type="button" className="filter-button" disabled={loading} onClick={() => { void load(page) }}>{t('ingestionRefresh')}</button>
    </div>
    {loading && !history && <p className="news-state" role="status">{t('ingestionHistoryLoading')}</p>}
    {history && history.items.length === 0 && <p className="news-state">{t('ingestionHistoryEmpty')}</p>}
    {history && history.items.length > 0 && <div className="ingestion-table-wrapper">
      <table className="ingestion-table">
        <caption>{t('ingestionTable')}</caption>
        <thead><tr>{tableHeadings.map(key => <th key={key}>{t(key, { zone: timeZoneLabel })}</th>)}</tr></thead>
        <tbody>{history.items.map(run => <tr key={run.id}>
          <td>#{run.id}</td>
          <td><time dateTime={run.startedAt}>{formatDateTime(run.startedAt, false)}</time><br />
            {run.finishedAt ? <time dateTime={run.finishedAt}>{t('ingestionFinishedAt', { time: formatDateTime(run.finishedAt, false) })}</time>
              : <span>{t('ingestionInProgress')}</span>}
          </td>
          <td>{t(run.trigger === 'MANUAL' ? 'ingestionManual' : 'ingestionScheduled')}</td>
          <td><span className={`ingestion-status ${run.status.toLowerCase()}`}>{t(labels[run.status])}</span></td>
          <td>{formatNumber(run.fetchedCount)}</td><td>{formatNumber(run.savedCount)}</td>
          <td>{formatNumber(run.duplicateCount)}</td><td>{formatNumber(run.failedCount)}</td>
          <td className="ingestion-error">{run.errorSummary ?? '—'}</td>
        </tr>)}</tbody>
      </table>
    </div>}
    {history && history.totalPages > 1 && <Pagination page={page} totalPages={history.totalPages} label={t('ingestionPages')}
      onPageChange={setPage} disabled={loading} />}
    <IgdbSyncPanel token={token} onAuthFailure={onAuthFailure} />
    <PriceSyncPanel token={token} onAuthFailure={onAuthFailure} />
  </main>
}
