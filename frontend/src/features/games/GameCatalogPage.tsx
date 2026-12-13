import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, isAuthFailure } from '../../shared/api'
import { localizedGameName, trustedThumbnail } from '../../shared/articles'
import GameBookmarkButton from './GameBookmarkButton'
import { cachedPriceNeedsRefresh, GamePriceSummary } from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'
import { useHashChange } from '../../shared/hooks/useHashChange'
import type { PageResponse } from '../../shared/api'
import Pagination from '../../shared/components/Pagination'
import Icon from '../../shared/components/Icon'
import { IconButton, IconLink } from '../../shared/components/IconAction'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { countryLabel, useRegion } from '../../shared/contexts/RegionContext'
import { hashUrl } from '../../shared/routing'
import { useApiQuery } from '../../shared/hooks/useApiQuery'

type CatalogGame = {
  id: number; name: string; englishName?: string | null; steamAppId: number; coverUrl: string | null; genres: string[]
  releaseDate: string | null; publishedArticleCount: number; price: GamePrice; bookmarked: boolean
}
type Catalog = PageResponse<CatalogGame>

function readRoute() {
  const url = hashUrl(window.location.hash || '#/games')
  const page = url.searchParams.get('page') ?? '0'
  return { page: /^\d{1,6}$/.test(page) ? Number(page) : 0, q: (url.searchParams.get('q') ?? '').slice(0, 100), hasCountry: url.searchParams.has('country') }
}

export default function GameCatalogPage({ token, onAuthFailure }: { token?: string; onAuthFailure: (failure: ApiError) => void }) {
  const { locale, t, formatDate, formatNumber, showError } = useLocale()
  const { country, ready } = useRegion()
  const [route, setRoute] = useState(readRoute)
  const [query, setQuery] = useState(route.q)
  const queryPath = (() => {
    if (!ready) return null
    const params = new URLSearchParams({ page: String(route.page), size: '20' })
    if (country) params.set('country', country)
    params.set('q', route.q)
    return `/games/catalog?${params}`
  })()
  const { data, setData, error, loading, refetch } = useApiQuery<Catalog>(queryPath, token)

  useHashChange(() => setRoute(readRoute()))
  useEffect(() => { setQuery(route.q) }, [route.q])

  useEffect(() => {
    if (token && error && isAuthFailure(error)) onAuthFailure(error)
  }, [error, onAuthFailure, token])

  function listUrl(page: number, q = route.q) {
    const params = new URLSearchParams()
    if (page > 0) params.set('page', String(page))
    if (q.trim()) params.set('q', q.trim())
    if (route.hasCountry && country) params.set('country', country)
    return '#/games' + (params.size ? `?${params}` : '')
  }
  function search(event: FormEvent) { event.preventDefault(); window.location.hash = listUrl(0, query) }

  return <main className="news-layout game-catalog-layout">
    <div className="news-heading">
      <div>
        <span className="eyebrow">{t('navGames')}</span>
        <h1>{t('catalogTitle')}</h1>
        <p>{t('catalogIntro')}</p>
      </div>
    </div>
    <form className="news-filters catalog-filters" role="search" onSubmit={search}>
      <div className="news-search">
        <label htmlFor="catalog-search">{t('catalogSearch')}</label>
        <div>
          <input id="catalog-search" type="search" maxLength={100} value={query}
            onChange={event => setQuery(event.target.value)} />
          <IconButton type="submit" icon="search" label={t('catalogSearchButton')} />
        </div>
      </div>
      <div className="catalog-filter-links">
        <IconLink className="filter-button" icon="news" label={t('catalogNewsLink')} href="#/articles" />
        {token && <IconLink className="filter-button" icon="star" label={t('catalogBookmarksLink')} href="#/my-page" />}
      </div>
    </form>
    {ready && error && !(token && isAuthFailure(error)) ? <div className="news-state">
      <p className="error" role="alert">{showError(error, 'catalogError')}</p>
      <IconButton icon="refresh" label={t('retryAction')} onClick={refetch} />
    </div>
      : !ready || loading || !data ? <p className="news-state" role="status">{t('catalogLoading')}</p> : <>
        <div className="list-summary">
          <h2>{t('navGames')} <span>{formatNumber(data.totalElements)}</span></h2>
          {country && <span>{t('catalogRegion', { country: countryLabel(country, t) })}</span>}
        </div>
        {data.items.some(game => cachedPriceNeedsRefresh(game.price)) && <p className="field-help">{t('cachedRegionHint')}</p>}
        {data.items.length ? <ul className="game-catalog-grid">{data.items.map(game => {
          const coverUrl = trustedThumbnail(game.coverUrl)
          const newsLabel = t('catalogLatestNews', { count: formatNumber(game.publishedArticleCount) })
          return <li className="game-catalog-card" key={game.id}>
          <a href={`#/games/${game.id}`} className="game-catalog-cover"
            aria-label={t('catalogOpenGame', { name: localizedGameName(game, locale) })}>
            {coverUrl ? <img src={coverUrl} alt="" loading="lazy" decoding="async"
              referrerPolicy="no-referrer" onError={event => { event.currentTarget.hidden = true }} />
              : <span aria-hidden="true">G.</span>}
          </a>
          <div className="game-catalog-content"><h3><a href={`#/games/${game.id}`}>{localizedGameName(game, locale)}</a></h3>
            <div className="card-meta">
              <p className="field-help">{game.genres.join(' · ') || t('noGenres')}</p>
              {game.releaseDate && <p className="field-help">{formatDate(game.releaseDate)}</p>}
            </div>
            <GamePriceSummary price={game.price} />
            <div className="card-actions">
              <a className="text-button with-icon" href={`#/articles?gameId=${game.id}`} title={newsLabel}>
                <Icon name="news" />
                <span className="sr-only">{newsLabel}</span>
                <span aria-hidden="true">{formatNumber(game.publishedArticleCount)}</span>
              </a>
              <GameBookmarkButton gameId={game.id} bookmarked={game.bookmarked} token={token} onAuthFailure={onAuthFailure}
                onChange={bookmarked => setData(current => current && { ...current, items: current.items.map(item => item.id === game.id ? { ...item, bookmarked } : item) })} />
            </div>
          </div>
        </li> })}</ul> : <div className="news-state">
          <p>{t(route.q ? 'catalogNoResults' : 'catalogEmpty')}</p>
          {route.q && <IconLink className="filter-button" icon="gamepad" label={t('catalogAll')} href={listUrl(0, '')} />}
        </div>}
        {(route.page > 0 || data.totalPages > 1) && <Pagination page={route.page} totalPages={data.totalPages}
          label={t('catalogPages')} hrefForPage={listUrl} />}
      </>}
  </main>
}
