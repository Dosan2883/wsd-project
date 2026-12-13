import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { localizedGameName, trustedThumbnail } from '../../shared/articles'
import { cachedPriceNeedsRefresh, GamePriceSummary } from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'
import type { PageResponse } from '../../shared/api'
import Pagination from '../../shared/components/Pagination'
import Icon from '../../shared/components/Icon'
import { IconButton, IconLink } from '../../shared/components/IconAction'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { useRegion } from '../../shared/contexts/RegionContext'

type Bookmark = {
  gameId: number; name: string; englishName?: string | null; steamAppId: number; coverUrl: string | null; genres: string[]
  releaseDate: string | null; publishedArticleCount: number; price: GamePrice; bookmarkedAt: string
}
type Bookmarks = PageResponse<Bookmark>

export default function BookmarkList({ token, onAuthFailure }: {
  token: string; onAuthFailure: (failure: ApiError) => void
}) {
  const { locale, t, formatDate, formatDateTime, formatNumber, showError } = useLocale()
  const { country, ready } = useRegion()
  const [page, setPage] = useState(0)
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<Bookmarks | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [writeError, setWriteError] = useState<ApiError | null>(null)
  const [removed, setRemoved] = useState(false)
  const [removing, setRemoving] = useState<number | null>(null)
  const mutation = useAbortableAction()

  useEffect(() => {
    if (!ready) return
    const controller = new AbortController()
    setData(null); setError(null)
    const params = new URLSearchParams({ page: String(page), size: '20' })
    if (country) params.set('country', country)
    api<Bookmarks>(`/me/bookmarks?${params}`, { token, signal: controller.signal }).then(result => {
      if (controller.signal.aborted) return
      if (result.items.length === 0 && page > 0) {
        const lastPage = Math.max(0, result.totalPages - 1)
        if (lastPage !== page) setPage(lastPage)
        else setData(result)
      } else setData(result)
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    })
    return () => controller.abort()
  }, [token, page, country, ready, revision, onAuthFailure])

  useEffect(() => mutation.cancel, [token, mutation.cancel])

  async function remove(gameId: number) {
    const controller = mutation.start()
    if (!controller) return
    setRemoving(gameId); setWriteError(null); setRemoved(false)
    try {
      await api(`/games/${gameId}/bookmark`, { method: 'DELETE', token, signal: controller.signal })
      if (controller.signal.aborted) return
      setRemoved(true)
      setRevision(value => value + 1)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setWriteError(failure)
    } finally {
      mutation.finish(controller)
      if (!controller.signal.aborted) setRemoving(null)
    }
  }

  return <main className="news-layout bookmark-layout">
    <div className="report-heading"><h1>{t('navMyPage')}</h1><IconLink icon="settings" label={t('navAccount')} href="#/account" /></div>
    <div className="list-summary"><h2>{t('favoritesTitle')} {data && <span>{formatNumber(data.totalElements)}</span>}</h2>
      <IconLink icon="news" label={t('favoritesNews')} href="#/articles?onlyBookmarkedGames=true" /></div>
    {removed && <p className="notice" role="status">{t('favoritesRemoved')}</p>}
    {writeError && <p className="error" role="alert">{showError(writeError, 'favoritesRemoveError')}</p>}
    {ready && error ? <div className="news-state"><p className="error" role="alert">{showError(error, 'favoritesError')}</p>
      <IconButton icon="refresh" label={t('retryAction')} onClick={() => setRevision(value => value + 1)} /></div>
      : !ready || !data ? <p className="news-state" role="status">{t('favoritesLoading')}</p> : <>
        {data.items.some(item => cachedPriceNeedsRefresh(item.price)) && <p className="field-help">{t('cachedRegionHint')}</p>}
        {data.items.length === 0 ? <div className="news-state"><p>{t('favoritesEmpty')}</p><IconLink className="filter-button" icon="gamepad" label={t('browseGames')} href="#/games" /></div>
          : <ul className="bookmark-list">{data.items.map(item => {
            const thumbnailUrl = trustedThumbnail(item.coverUrl)
            const newsLabel = t('favoritesLatest', { count: formatNumber(item.publishedArticleCount) })
            return <li className="bookmark-entry" key={item.gameId}>
            <div className="bookmark-content">
              {thumbnailUrl && <img className="bookmark-thumbnail" src={thumbnailUrl} alt="" loading="lazy"
                decoding="async" referrerPolicy="no-referrer" onError={event => { event.currentTarget.hidden = true }} />}
              <div>
                <h3><a href={`#/games/${item.gameId}`}>{localizedGameName(item, locale)}</a></h3>
                <div className="card-meta">
                  <p className="field-help">{item.genres.join(' · ') || t('noGenres')}</p>
                  {item.releaseDate && <p className="field-help">{t('detailRelease')} {formatDate(item.releaseDate)}</p>}
                </div>
                <GamePriceSummary price={item.price} />
                <a className="text-button with-icon" href={`#/articles?gameId=${item.gameId}`} title={newsLabel}>
                  <Icon name="news" />
                  <span className="sr-only">{newsLabel}</span>
                  <span aria-hidden="true">{formatNumber(item.publishedArticleCount)}</span>
                </a>
              </div>
            </div>
            <div className="bookmark-footer">
              <span className="field-help">{t('favoritesSaved')} <time dateTime={item.bookmarkedAt}>{formatDateTime(item.bookmarkedAt)}</time></span>
              <IconButton className="filter-button bookmark-toggle" icon="star" filled busy={removing === item.gameId}
                disabled={removing !== null} label={t(removing === item.gameId ? 'favoritesRemoving' : 'favoritesRemove')}
                onClick={() => void remove(item.gameId)} />
            </div>
          </li> })}</ul>}
        {(page > 0 || data.totalPages > 1) && <Pagination page={page} totalPages={data.totalPages} label={t('favoritesPages')}
          onPageChange={setPage} disabled={removing !== null} pageLabel={current => t('favoritesPage', { page: formatNumber(current + 1) })} />}
      </>}
  </main>
}
