import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { IconButton, StatList } from '../../shared/components/IconAction'

type SyncResult = { total: number; synced: number; unmapped: number; failed: number; errors: { gameId: number; message: string }[] }

export default function IgdbSyncPanel({ token, onAuthFailure }: { token: string; onAuthFailure: (failure: ApiError) => void }) {
  const { t, showError, formatNumber } = useLocale()
  const [pending, setPending] = useState(false)
  const [result, setResult] = useState<SyncResult | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const request = useAbortableAction()

  useEffect(() => {
    setPending(false); setResult(null); setError(null)
    return request.cancel
  }, [token, request.cancel])

  async function sync() {
    const controller = request.start()
    if (!controller) return
    setPending(true); setResult(null); setError(null)
    try {
      const completed = await api<SyncResult>('/admin/games/sync-igdb', { method: 'POST', token, signal: controller.signal })
      if (!controller.signal.aborted) setResult(completed)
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

  return <section className="igdb-sync-section" aria-labelledby="igdb-sync-title">
    <div className="ingestion-controls"><div><h2 id="igdb-sync-title">{t('igdbTitle')}</h2><p>{t('igdbIntro')}</p></div>
      <IconButton className="primary-button ingestion-start" icon="refresh" busy={pending} disabled={pending}
        label={t(pending ? 'igdbPending' : 'igdbSync')} onClick={() => { void sync() }} />
    </div>
    {error && <p className="error" role="alert">{showError(error, 'igdbSyncError')}</p>}
    {result && <div className="notice" role="status">
      <p className="result-title">{t('igdbResultTitle')}</p>
      <StatList items={[
        { label: t('statTotal'), value: formatNumber(result.total) },
        { label: t('statSynced'), value: formatNumber(result.synced) },
        { label: t('statUnmapped'), value: formatNumber(result.unmapped) },
        { label: t('statFailed'), value: formatNumber(result.failed) },
      ]} />
      {result.errors.length > 0 && <ul>{result.errors.map((item, index) => <li key={`${item.gameId}-${index}`}>
        <a href={`#/games/${item.gameId}`}>{t('igdbGameId', { id: item.gameId })}</a> · {item.message}
      </li>)}</ul>}
    </div>}
  </section>
}
