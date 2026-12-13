import { useEffect, useId, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { countryLabel, useRegion } from '../../shared/contexts/RegionContext'
import { IconButton, StatList } from '../../shared/components/IconAction'

type PriceSyncSummary = { total: number; available: number; noListing: number; unmapped: number; failed: number }

export default function PriceSyncPanel({ token, onAuthFailure }: { token: string; onAuthFailure: (failure: ApiError) => void }) {
  const { t, formatDateTime, formatNumber, showError } = useLocale()
  const { country, countries, ready } = useRegion()
  const countryId = useId()
  const [selectedCountry, setSelectedCountry] = useState<string | null>(null)
  const syncCountry = selectedCountry && countries.some(option => option.code === selectedCountry) ? selectedCountry : countries.length ? country : null
  const [pending, setPending] = useState(false)
  const [completed, setCompleted] = useState<{ summary: PriceSyncSummary; finishedAt: string; country: string | null } | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const request = useAbortableAction()

  useEffect(() => {
    setPending(false)
    setCompleted(null)
    setError(null)
    return request.cancel
  }, [token, request.cancel])

  async function sync() {
    const controller = request.start()
    if (!controller) return
    setPending(true)
    setError(null)
    try {
      const query = syncCountry ? `?${new URLSearchParams({ country: syncCountry })}` : ''
      const summary = await api<PriceSyncSummary>(`/admin/prices/sync${query}`, { method: 'POST', token, signal: controller.signal })
      if (!controller.signal.aborted) setCompleted({ summary, finishedAt: new Date().toISOString(), country: syncCountry })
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

  return <section className="price-sync-section" aria-labelledby="price-sync-title">
    <div className="ingestion-controls">
      <div className="price-sync-info">
        <h2 id="price-sync-title">{t('priceSyncTitle')}</h2>
        {syncCountry && <label className="preference-label" htmlFor={countryId}>{t('priceSyncCountry')}
          <select id={countryId} value={syncCountry} disabled={pending} onChange={event => setSelectedCountry(event.target.value)}>
            {countries.map(option => <option key={option.code} value={option.code}>{countryLabel(option.code, t)} · {option.currency}</option>)}
          </select>
        </label>}
      </div>
      <IconButton className="primary-button ingestion-start" icon="refresh" busy={pending} disabled={pending || !ready}
        label={t(pending ? 'priceSyncPending' : 'priceSyncStart')} onClick={() => { void sync() }} />
    </div>
    {error && <p className="error" role="alert">{showError(error, 'priceSyncError')}</p>}
    {completed && <div className="notice" role="status">
      {completed.country && <p className="result-title">{countryLabel(completed.country, t)}</p>}
      <StatList items={[
        { label: t('statTotal'), value: formatNumber(completed.summary.total) },
        { label: t('priceStatAvailable'), value: formatNumber(completed.summary.available) },
        { label: t('priceStatNoListing'), value: formatNumber(completed.summary.noListing) },
        { label: t('priceStatUnmapped'), value: formatNumber(completed.summary.unmapped) },
        { label: t('statFailed'), value: formatNumber(completed.summary.failed) },
      ]} />
      <p className="field-help">{t('priceSyncFinished')} <time dateTime={completed.finishedAt}>{formatDateTime(completed.finishedAt, true)}</time></p>
    </div>}
  </section>
}
