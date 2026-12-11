import { useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'

type ArchiveResult = {
  savedCount: number
  exhausted: boolean
  totalPublishedCount: number
}

export default function ArticleArchiveControls({
  gameId, canLoad, exhausted, token, onLoaded, onAuthFailure,
}: {
  gameId: number
  canLoad: boolean
  exhausted: boolean
  token?: string
  onLoaded: (totalPublishedCount: number) => void
  onAuthFailure: (failure: ApiError) => void
}) {
  const { t, showError } = useLocale()
  const request = useAbortableAction()
  const [loading, setLoading] = useState(false)
  const [result, setResult] = useState<ArchiveResult | null>(null)
  const [error, setError] = useState<ApiError | null>(null)

  async function loadOlder() {
    if (!token) return
    const controller = request.start()
    if (!controller) return
    setLoading(true)
    setError(null)
    try {
      const response = await api<ArchiveResult>(`/games/${gameId}/news/archive`, {
        method: 'POST', token, signal: controller.signal,
      })
      if (controller.signal.aborted) return
      setResult(response)
      if (response.savedCount > 0) onLoaded(response.totalPublishedCount)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    } finally {
      request.finish(controller)
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  if (!canLoad && !exhausted) return null

  return <div className="article-archive">
    {result?.exhausted || exhausted ? <p role="status">{t(result?.exhausted ? 'archiveCompleted' : 'archiveExhausted')}</p>
      : token ? <>
        <button type="button" className="filter-button" disabled={loading} onClick={() => void loadOlder()}>
          {loading && <span className="news-spinner" aria-hidden="true" />}
          {t(loading ? 'archiveLoading' : 'archiveLoadOlder')}
        </button>
        {error ? <p role="alert" className="error">{showError(error, 'archiveUnavailable')}</p>
          : result?.savedCount === 0 && !loading && <p role="status">{t('archiveNoNewArticles')}</p>}
      </> : <a className="text-button" href="#/login">{t('archiveLoginLink')}</a>}
  </div>
}
