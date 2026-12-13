import { useEffect, useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import type { ArticleDetail, ArticlePage, Game } from '../../shared/articles'
import { localizedGameName, safeHttpLink, trustedThumbnail } from '../../shared/articles'
import { useLocale } from '../../shared/i18n/LocaleContext'
import SteamGamePicker from './SteamGamePicker'
import ReportForm from '../reports/ReportForm'
import ArticleComments from './ArticleComments'
import ArticleReactions from './ArticleReactions'
import SteamBbcodeRenderer from './SteamBbcodeRenderer'
import { containsSteamImageInNodes, parseSteamBbcode } from '../../shared/steamBbcode'
import type { SteamGame } from './SteamGamePicker'
import { useHashChange } from '../../shared/hooks/useHashChange'
import Pagination from '../../shared/components/Pagination'
import ArticleArchiveControls from './ArticleArchiveControls'
import { hashUrl } from '../../shared/routing'
import { IconButton, IconLink } from '../../shared/components/IconAction'

function readRoute() {
  const url = hashUrl(window.location.hash || '#/articles')
  const match = url.pathname.match(/^\/articles\/([1-9]\d*)$/)
  const pageText = url.searchParams.get('page') ?? '0'
  const appId = url.searchParams.get('steamAppId') ?? ''
  const steamAppId = /^[1-9]\d{0,9}$/.test(appId) && Number(appId) <= 4294967295 ? appId : ''
  return {
    id: match?.[1] ?? null,
    invalid: !['/', '/articles'].includes(url.pathname) && !match,
    page: /^\d{1,6}$/.test(pageText) ? Number(pageText) : 0,
    gameId: steamAppId ? '' : (url.searchParams.get('gameId') ?? ''),
    steamAppId,
    gameName: (url.searchParams.get('gameName') ?? '').slice(0, 150).trim(),
    q: (url.searchParams.get('q') ?? '').slice(0, 100),
    onlyBookmarkedGames: url.searchParams.get('onlyBookmarkedGames') === 'true',
    search: url.search,
  }
}

export default function ArticleBrowser({ token, onSessionExpired }: { token?: string; onSessionExpired: (failure: ApiError) => void }) {
  const { locale, t, formatDateTime, formatNumber, showError } = useLocale()
  const [route, setRoute] = useState(readRoute)
  const [query, setQuery] = useState(route.q)
  const [games, setGames] = useState<Game[]>([])
  const [gamesError, setGamesError] = useState<ApiError | null>(null)
  const [showSteamGames, setShowSteamGames] = useState(false)
  const [list, setList] = useState<ArticlePage | null>(null)
  const [detail, setDetail] = useState<ArticleDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiError | null>(null)
  const [retry, setRetry] = useState(0)

  useHashChange(() => setRoute(readRoute()))

  useEffect(() => { setQuery(route.q) }, [route.q])

  useEffect(() => {
    const controller = new AbortController()
    setGamesError(null)
    api<Game[]>('/games', { signal: controller.signal }).then(availableGames => {
      if (!controller.signal.aborted) setGames(availableGames)
    }).catch(caught => {
      if (!controller.signal.aborted) {
        setGames([])
        setGamesError(toApiError(caught, ''))
      }
    })
    return () => controller.abort()
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    setLoading(true); setError(null); setList(null); setDetail(null)
    async function load() {
      try {
        if (route.invalid) throw new ApiError(404, 'ARTICLE_NOT_FOUND', '')
        if (route.id) {
          const article = await api<ArticleDetail>(`/articles/${route.id}`, { token, signal: controller.signal })
          if (!controller.signal.aborted) setDetail(article)
        } else {
          if (route.onlyBookmarkedGames && !token) throw new ApiError(401, 'UNAUTHENTICATED', '')
          const params = new URLSearchParams({ page: String(route.page), size: '10', q: route.q })
          if (route.onlyBookmarkedGames) params.set('onlyBookmarkedGames', 'true')
          if (route.gameId) params.set('gameId', route.gameId)
          if (route.steamAppId) {
            params.set('steamAppId', route.steamAppId)
            if (route.gameName) params.set('gameName', route.gameName)
          }
          const articles = await api<ArticlePage>(`/articles?${params}`, { token, signal: controller.signal })
          if (!controller.signal.aborted) setList(articles)
        }
      } catch (caught) {
        if (controller.signal.aborted) return
        const failure = toApiError(caught, '')
        if (token && isAuthFailure(failure)) onSessionExpired(failure)
        else setError(failure)
      } finally { if (!controller.signal.aborted) setLoading(false) }
    }
    void load()
    return () => controller.abort()
  }, [token, route.id, route.invalid, route.page, route.gameId, route.steamAppId, route.gameName, route.q, route.onlyBookmarkedGames, retry, onSessionExpired])

  function listUrl(page: number, q = route.q, filter: { gameId?: string; steamAppId?: string; gameName?: string } = route, onlyBookmarkedGames = route.onlyBookmarkedGames) {
    const params = new URLSearchParams()
    if (page > 0) params.set('page', String(page))
    if (q.trim()) params.set('q', q.trim())
    if (onlyBookmarkedGames) params.set('onlyBookmarkedGames', 'true')
    if (filter.gameId) params.set('gameId', filter.gameId)
    if (filter.steamAppId) {
      params.set('steamAppId', filter.steamAppId)
      if (filter.gameName) params.set('gameName', filter.gameName.slice(0, 150))
    }
    return '#/articles' + (params.size ? `?${params}` : '')
  }

  function search(event: FormEvent) { event.preventDefault(); window.location.hash = listUrl(0, query) }
  function selectSteamGame(game: SteamGame) {
    setShowSteamGames(false)
    window.location.hash = listUrl(0, route.q, { steamAppId: String(game.steamAppId), gameName: game.name })
  }

  function changeGame(value: string) {
    setShowSteamGames(false)
    const filter = value.startsWith('steam-')
      ? { steamAppId: value.slice(6), gameName: route.gameName }
      : { gameId: value }
    window.location.hash = listUrl(0, route.q, filter)
  }

  const link = detail ? safeHttpLink(detail.originalUrl) : null
  const richBody = detail?.bodyFormat === 'STEAM_BBCODE' && detail.bodyBbcode?.trim() ? detail.bodyBbcode : null
  const richNodes = useMemo(() => richBody ? parseSteamBbcode(richBody) : null, [richBody])
  const duplicateThumbnail = useMemo(() => Boolean(richNodes && detail?.thumbnailUrl
    && containsSteamImageInNodes(richNodes, detail.thumbnailUrl)), [richNodes, detail?.thumbnailUrl])
  const detailThumbnail = detail ? trustedThumbnail(detail.thumbnailUrl) : null
  const steamGame = games.find(game => String(game.steamAppId) === route.steamAppId)
  const remoteGame = route.steamAppId && !steamGame
  const selectedGame = remoteGame ? `steam-${route.steamAppId}` : (steamGame ? String(steamGame.id) : route.gameId)
  const selectedGameDetail = steamGame ?? games.find(game => String(game.id) === route.gameId)
  const searched = Boolean(route.q || route.gameId || route.steamAppId || route.onlyBookmarkedGames)
  const pageMissing = list && list.totalPages > 0 && list.page >= list.totalPages
  const archiveEligible = Boolean(route.gameId || route.steamAppId) && !route.q.trim() && !route.onlyBookmarkedGames
  const lastPage = list && !pageMissing && (list.totalPages === 0 ? list.canLoadOlder : list.page + 1 >= list.totalPages)
  return <main className="news-layout">
    <div className="news-heading">
      <div>
        <span className="eyebrow">{t('gameNews')}</span>
        <h1>{t(route.id ? 'articleDetailHeading' : 'articleListHeading')}</h1>
        <p>{t('articleIntro')}</p>
      </div>
      <span className="news-mark" aria-hidden="true">G.</span>
    </div>
    {!route.id && !route.invalid && <form className="news-filters" onSubmit={search} role="search">
      <div className="news-search">
        <label htmlFor="article-search">{t('articleTitleSearch')}</label>
        <div>
          <input id="article-search" type="search" placeholder={t('articleSearchPlaceholder')} maxLength={100}
            value={query} onChange={event => setQuery(event.target.value)} />
          <IconButton type="submit" icon="search" label={t('articleSearch')} />
        </div>
      </div>
      <div className="news-filter-row">
        <div className="game-filter">
          <label htmlFor="game-filter">{t('articleGameFilter')}</label>
          <div className="game-filter-actions">
            <select id="game-filter" value={selectedGame} onChange={event => changeGame(event.target.value)}>
              <option value="">{t('articleAllGames')}</option>
              {games.map(game => <option key={game.id} value={game.id}>{localizedGameName(game, locale)}</option>)}
              {remoteGame && <option value={selectedGame}>{route.gameName || t('articleSteamGame', { id: route.steamAppId })}</option>}
            </select>
            <IconButton icon="gamepad" label={t('articleSearchSteam')} aria-expanded={showSteamGames}
              aria-controls={showSteamGames ? 'steam-picker' : undefined}
              onClick={() => setShowSteamGames(value => !value)} />
            {selectedGameDetail && <IconLink className="filter-button" icon="arrowRight" label={t('articleSelectedGame')}
              href={`#/games/${selectedGameDetail.id}`} />}
          </div>
          {gamesError && <p className="field-help" role="status">{showError(gamesError, 'articleGameLoadError')}</p>}
        </div>
        <div className="interest-filter">{token ? <label>
          <input type="checkbox" checked={route.onlyBookmarkedGames}
            onChange={event => { window.location.hash = listUrl(0, route.q, route, event.target.checked) }} />
          {t('articleBookmarkedOnly')}
        </label> : <a className="text-button" href="#/login">{t('articleBookmarkLoginLink')}</a>}</div>
      </div>
    </form>}
    {showSteamGames && !route.id && !route.invalid && <SteamGamePicker onSelect={selectSteamGame} onClose={() => setShowSteamGames(false)} />}
    {loading && <p className="news-state news-loading" role="status"><span className="news-spinner" aria-hidden="true" />{t('articleLoading')}</p>}
    {error && <div className="news-state">
      {error.status === 404 && <h2>{t('articleUnavailable')}</h2>}
      <p className="error" role="alert">{error.status === 401 && !token && route.onlyBookmarkedGames
        ? t('articleBookmarkLoginRequired') : showError(error, 'articleLoadError')}</p>
      <div className="state-actions">
        {error.status === 401 && !token && <a className="text-button" href="#/login">{t('articleLogin')}</a>}
        {error.status !== 404 && <IconButton icon="refresh" label={t('articleRetry')} onClick={() => setRetry(value => value + 1)} />}
        {(route.id || route.invalid) && <IconLink className="filter-button" icon="arrowLeft" label={t('articleReturnToList')} href={listUrl(route.page)} />}
      </div>
    </div>}
    {!loading && list && <>
      <div className="list-summary"><h2>{t('articlePublished')} <span>{formatNumber(list.totalElements)}</span></h2><span>{t('articleNewest')}</span></div>
      {pageMissing ? (
        <div className="news-state">
          <h2>{t('articlePageMissing')}</h2>
          <IconLink className="filter-button" icon="chevronLeft" label={t('articleFirstPage')} href={listUrl(0)} />
        </div>
      ) : list.items.length === 0 ? (
        <div className="news-state">
          <h2>{t(route.steamAppId && !route.q ? 'articleGameEmpty' : searched ? 'articleSearchEmpty' : 'articleListEmpty')}</h2>
          <p>{t(searched ? 'articleSearchAgain' : 'articleListEmptyHint')}</p>
          {(searched || route.page > 0) && <IconLink className="filter-button" icon="news" label={t('articleShowAll')} href="#/articles" />}
        </div>
      ) : <div className="article-grid">{list.items.map(article => {
        const thumbnailUrl = trustedThumbnail(article.thumbnailUrl)
        return <article className="article-card" key={article.id}>
          {thumbnailUrl && <img key={article.thumbnailUrl} className="article-thumbnail" src={thumbnailUrl} alt=""
            loading="lazy" decoding="async" referrerPolicy="no-referrer"
            onError={event => { event.currentTarget.hidden = true }} />}
          <div className="article-card-meta">
            {article.game
              ? <a className="game-label" href={`#/games/${article.game.id}`}>{localizedGameName(article.game, locale)}</a>
              : <span className="game-label unclassified">{t('articleUnclassified')}</span>}
          </div>
          <h3><a href={`#/articles/${article.id}${route.search}`}>{article.title}</a></h3>
          <p>{article.excerpt}</p>
          <div className="article-card-footer">
            <span>{article.source.name}</span>
            <time dateTime={article.publishedAt}>{formatDateTime(article.publishedAt)}</time>
          </div>
      </article> })}</div>}
      {!pageMissing && list.totalPages > 1 && <Pagination page={list.page} totalPages={list.totalPages}
        label={t('articlePagination')} hrefForPage={page => listUrl(page)} />}
      {lastPage && (archiveEligible ? list.archiveGameId && <ArticleArchiveControls
        key={`${list.archiveGameId}:${route.search}:${Boolean(token)}`} gameId={list.archiveGameId}
        canLoad={Boolean(list.canLoadOlder)} exhausted={Boolean(list.archiveExhausted)} token={token} onAuthFailure={onSessionExpired}
        onLoaded={total => {
          if ((list.page + 1) * list.size < total) window.location.hash = listUrl(list.page + 1)
          else setRetry(value => value + 1)
        }} /> : <div className="article-archive"><p>{t('archiveGameFilterHint')}</p></div>)}
    </>}
    {!loading && detail && <>
      <div className="page-toolbar">
        <IconLink className="text-button back-to-list" icon="arrowLeft" label={t('articleBackToList')} href={listUrl(route.page)} />
      </div>
      <article className="article-detail">
        {!duplicateThumbnail && detailThumbnail && <img key={detail.thumbnailUrl} className="detail-thumbnail"
          src={detailThumbnail} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer"
          onError={event => { event.currentTarget.hidden = true }} />}
        <div className="article-card-meta">
          {detail.game
            ? <a className="game-label" href={`#/games/${detail.game.id}`}>{localizedGameName(detail.game, locale)}</a>
            : <span className="game-label unclassified">{t('articleUnclassified')}</span>}
        </div>
        <h2>{detail.title}</h2>
        <div className="detail-meta">
          <span>{detail.source.name}</span>
          <time dateTime={detail.publishedAt}>{formatDateTime(detail.publishedAt, true)}</time>
        </div>
        {richBody ? <SteamBbcodeRenderer key={`body:${detail.id}`} bbcode={richBody} parsedNodes={richNodes ?? undefined} /> : <div className="article-body">{detail.body}</div>}
        {link && <div className="article-external-bar">
          <IconLink className="filter-button original-link" icon="external" label={t('articleViewOriginal')} href={link} target="_blank" rel="noopener noreferrer" />
        </div>}
        <ArticleReactions key={`reactions:${detail.id}`} articleId={detail.id} token={token} onAuthFailure={onSessionExpired} />
        <ReportForm key={`report:${detail.id}:${Boolean(token)}`} id={detail.id} token={token} onAuthFailure={onSessionExpired} />
        <ArticleComments key={`comments:${detail.id}`} articleId={detail.id} token={token} onAuthFailure={onSessionExpired} />
      </article>
    </>}
  </main>
}
