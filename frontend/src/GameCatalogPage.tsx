import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import { localizedGameName, trustedThumbnail } from './articles'
import GameBookmarkButton from './GameBookmarkButton'
import { cachedPriceNeedsRefresh, GamePriceSummary } from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'
import { useHashChange } from './useHashChange'
import type { PageResponse } from './api'
import Pagination from './Pagination'
import { useLocale } from './i18n/LocaleContext'
import { countryLabel, useRegion } from './RegionContext'

type CatalogGame = {
  id: number; name: string; englishName?: string | null; steamAppId: number; coverUrl: string | null; genres: string[]
  releaseDate: string | null; publishedArticleCount: number; price: GamePrice; bookmarked: boolean
}
type Catalog = PageResponse<CatalogGame>

function readRoute() {
  const url = new URL(window.location.hash.slice(1) || '/games', window.location.origin)
  const page = url.searchParams.get('page') ?? '0'
  return { page: /^\d{1,6}$/.test(page) ? Number(page) : 0, q: (url.searchParams.get('q') ?? '').slice(0, 100), hasCountry: url.searchParams.has('country') }
}

export default function GameCatalogPage({ token, onAuthFailure }: { token?: string; onAuthFailure: (failure: ApiError) => void }) {
  const { locale, t, formatDate, formatNumber, showError } = useLocale()
  const { country, ready } = useRegion()
  const [route, setRoute] = useState(readRoute)
  const [query, setQuery] = useState(route.q)
  const [data, setData] = useState<Catalog | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [revision, setRevision] = useState(0)

  useHashChange(() => setRoute(readRoute()))
  useEffect(() => { setQuery(route.q) }, [route.q])

  useEffect(() => {
    if (!ready) return
    const controller = new AbortController()
    setData(null); setError(null)
    const params = new URLSearchParams({ page: String(route.page), size: '20' })
    if (country) params.set('country', country)
    params.set('q', route.q)
    api<Catalog>(`/games/catalog?${params}`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (token && isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    })
    return () => controller.abort()
  }, [route.page, route.q, country, ready, token, revision, onAuthFailure])

  function listUrl(page: number, q = route.q) {
    const params = new URLSearchParams()
    if (page > 0) params.set('page', String(page))
    if (q.trim()) params.set('q', q.trim())
    if (route.hasCountry && country) params.set('country', country)
    return '#/games' + (params.size ? `?${params}` : '')
  }
  function search(event: FormEvent) { event.preventDefault(); window.location.hash = listUrl(0, query) }

  return <main className="news-layout game-catalog-layout">
    <div className="news-heading"><div><span className="eyebrow">{t('navGames')}</span><h1>{t('catalogTitle')}</h1><p>{t('catalogIntro')}</p></div></div>
    <form className="news-filters" role="search" onSubmit={search}>
      <div className="news-search"><label htmlFor="catalog-search">{t('catalogSearch')}</label><div><input id="catalog-search" type="search" maxLength={100} value={query} onChange={event => setQuery(event.target.value)} />
        <button className="filter-button" type="submit">{t('catalogSearchButton')}</button></div></div>
      <a className="text-button" href="#/articles">{t('catalogNewsLink')}</a>
      {token && <a className="text-button" href="#/my-page">{t('catalogBookmarksLink')}</a>}
    </form>
    {ready && error ? <div className="news-state"><p className="error" role="alert">{showError(error, 'catalogError')}</p><button className="filter-button" type="button" onClick={() => setRevision(value => value + 1)}>{t('retryAction')}</button></div>
      : !ready || !data ? <p className="news-state" role="status">{t('catalogLoading')}</p> : <>
        <div className="list-summary"><h2>{t('navGames')} <span>{formatNumber(data.totalElements)}</span></h2>{country && <span>{t('catalogRegion', { country: countryLabel(country, t) })}</span>}</div>
        {data.items.some(game => cachedPriceNeedsRefresh(game.price)) && <p className="field-help">{t('cachedRegionHint')}</p>}
        {data.items.length ? <ul className="game-catalog-grid">{data.items.map(game => <li className="game-catalog-card" key={game.id}>
          <a href={`#/games/${game.id}`} className="game-catalog-cover">{trustedThumbnail(game.coverUrl) ? <img src={trustedThumbnail(game.coverUrl)!} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer" onError={event => { event.currentTarget.hidden = true }} /> : <span aria-hidden="true">G.</span>}</a>
          <div className="game-catalog-content"><h3><a href={`#/games/${game.id}`}>{localizedGameName(game, locale)}</a></h3>
            <p className="field-help">{game.genres.join(' · ') || t('noGenres')}{game.releaseDate && ` · ${formatDate(game.releaseDate)}`}</p>
            <GamePriceSummary price={game.price} />
            <a className="text-button" href={`#/articles?gameId=${game.id}`}>{t('catalogLatestNews', { count: formatNumber(game.publishedArticleCount) })}</a>
            <GameBookmarkButton gameId={game.id} bookmarked={game.bookmarked} token={token} onAuthFailure={onAuthFailure}
              onChange={bookmarked => setData(current => current && { ...current, items: current.items.map(item => item.id === game.id ? { ...item, bookmarked } : item) })} />
          </div>
        </li>)}</ul> : <div className="news-state"><p>{t(route.q ? 'catalogNoResults' : 'catalogEmpty')}</p>{route.q && <a className="text-button" href={listUrl(0, '')}>{t('catalogAll')}</a>}</div>}
        {(route.page > 0 || data.totalPages > 1) && <Pagination page={route.page} totalPages={data.totalPages}
          label={t('catalogPages')} hrefForPage={listUrl} />}
      </>}
  </main>
}
