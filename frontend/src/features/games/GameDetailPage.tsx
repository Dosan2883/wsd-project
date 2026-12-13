import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import type { ArticleSummary, Game } from '../../shared/articles'
import { localizedGameName, safeHttpsLink, trustedThumbnail } from '../../shared/articles'
import GamePriceCard from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'
import GameBookmarkButton from './GameBookmarkButton'
import { IconButton, IconLink } from '../../shared/components/IconAction'
import { useHashChange } from '../../shared/hooks/useHashChange'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { useRegion } from '../../shared/contexts/RegionContext'
import { hashUrl } from '../../shared/routing'

type Company = { name: string; websiteUrl: string | null }
export type GameDetail = Game & {
  igdbId: number | null; summary: string | null; releaseDate: string | null; coverUrl: string | null
  genres: string[]; platforms: string[]; officialUrl: string | null
  syncStatus: 'PENDING' | 'SYNCED' | 'UNMAPPED' | 'FAILED'; syncedAt: string | null
  metadataSource: 'NONE' | 'IGDB' | 'STEAM'
  developers: Company[]; publishers: Company[]; supporting: Company[]; latestNews: ArticleSummary[]
  price: GamePrice; bookmarked: boolean
}

function readGameId() {
  return hashUrl(window.location.hash).pathname.match(/^\/games\/([1-9]\d{0,18})$/)?.[1] ?? null
}

const ignoreAuthFailure = () => {}

function CompanyList({ title, companies }: { title: string; companies: Company[] }) {
  const { t } = useLocale()
  return <section className="game-company-group"><h3>{title}</h3>{companies.length ? <ul>{companies.map((company, index) => {
    const link = safeHttpsLink(company.websiteUrl)
    return <li key={`${company.name}-${index}`}>{link ? <a href={link} target="_blank" rel="noopener noreferrer">{company.name} ↗</a> : company.name}</li>
  })}</ul> : <p>{t('infoMissing')}</p>}</section>
}

export default function GameDetailPage({ token, onAuthFailure = ignoreAuthFailure }: { token?: string; onAuthFailure?: (failure: ApiError) => void }) {
  const { locale, t, formatDate, formatDateTime, showError } = useLocale()
  const { country, ready } = useRegion()
  const [gameId, setGameId] = useState(readGameId)
  const [game, setGame] = useState<GameDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiError | null>(null)
  const [retry, setRetry] = useState(0)
  const [failedCover, setFailedCover] = useState<string | null>(null)
  useHashChange(() => setGameId(readGameId()))

  useEffect(() => {
    if (!ready) return
    const controller = new AbortController()
    setLoading(true); setError(null); setGame(null); setFailedCover(null)
    async function load() {
      try {
        if (!gameId) throw new ApiError(404, 'GAME_NOT_FOUND', '')
        const query = country ? `?${new URLSearchParams({ country })}` : ''
        const result = await api<GameDetail>(`/games/${gameId}${query}`, { token, signal: controller.signal })
        if (!controller.signal.aborted) setGame(result)
      } catch (caught) {
        if (controller.signal.aborted) return
        const failure = toApiError(caught, '')
        if (token && isAuthFailure(failure)) onAuthFailure(failure)
        else setError(failure)
      } finally { if (!controller.signal.aborted) setLoading(false) }
    }
    void load()
    return () => controller.abort()
  }, [gameId, country, ready, retry, token, onAuthFailure])

  const cover = trustedThumbnail(game?.coverUrl)
  const title = game ? localizedGameName(game, locale) : ''
  const hasMetadata = game?.metadataSource === 'IGDB' || game?.metadataSource === 'STEAM'
  const officialLink = safeHttpsLink(game?.officialUrl)
  const storeLink = game && Number.isInteger(game.steamAppId) && game.steamAppId > 0 && game.steamAppId <= 4294967295
    ? `https://store.steampowered.com/app/${game.steamAppId}/` : null
  return <main className="news-layout game-detail-layout">
    <div className="page-toolbar">
      <IconLink className="text-button back-to-list" icon="arrowLeft" label={t('detailBackNews')} href="#/articles" />
      <IconLink className="text-button" icon="gamepad" label={t('browseGames')} href="#/games" />
    </div>
    {(!ready || loading) && <p className="news-state news-loading" role="status"><span className="news-spinner" aria-hidden="true" />{t('detailLoading')}</p>}
    {ready && error && <section className="news-state">
      <h1>{t(error.status === 404 ? 'detailMissingTitle' : 'detailErrorTitle')}</h1>
      <p className="error" role="alert">{showError(error, 'detailError')}</p>
      {error.status !== 404 && <IconButton icon="refresh" label={t('retryAction')} onClick={() => setRetry(value => value + 1)} />}
    </section>}
    {ready && !loading && game && <>
      <article className="game-detail-card">
        <header className="game-detail-header">
          {cover && failedCover !== cover
            ? <img className="game-cover" src={cover} alt={t('detailCover', { name: title })}
              referrerPolicy="no-referrer" decoding="async" onError={() => setFailedCover(cover)} />
            : <div className="game-cover game-cover-placeholder" role="img" aria-label={t('detailCoverMissingLabel')}>
              <span aria-hidden="true">G.</span>
              <span>{t('detailCoverMissing')}</span>
            </div>}
          <div className="game-detail-heading"><span className="eyebrow">{t('detailLabel')}</span><h1>{title}</h1>
            <div className="game-external-links">
              <GameBookmarkButton gameId={game.id} bookmarked={game.bookmarked} token={token} onAuthFailure={onAuthFailure}
                onChange={bookmarked => setGame(current => current?.id === game.id ? { ...current, bookmarked } : current)} />
              {storeLink && <IconLink className="filter-button" icon="store" label={t('detailSteam')} href={storeLink} target="_blank" rel="noopener noreferrer" />}
              {officialLink && <IconLink className="filter-button" icon="globe" label={t('detailOfficial')} href={officialLink} target="_blank" rel="noopener noreferrer" />}
            </div>
            {!hasMetadata && (game.syncStatus === 'PENDING' || game.syncStatus === 'UNMAPPED') && <p className="notice">{t('detailMetadataPending')}</p>}
            {!hasMetadata && game.syncStatus === 'FAILED' && <p className="notice">{t('detailMetadataFailed')}</p>}
            {game.syncedAt && Number.isFinite(Date.parse(game.syncedAt)) && <p className="game-updated">
              {t('detailUpdated')} <time dateTime={game.syncedAt}>{formatDateTime(game.syncedAt, true)}</time>
            </p>}
          </div>
        </header>
        <dl className="game-metadata">
          <div><dt>{t('detailRelease')}</dt><dd>{game.releaseDate ? <time dateTime={game.releaseDate}>{formatDate(game.releaseDate)}</time> : t('infoMissing')}</dd></div>
          <div><dt>{t('detailGenre')}</dt><dd>{game.genres.length ? game.genres.map(genre => <span className="badge" key={genre}>{genre}</span>) : t('infoMissing')}</dd></div>
          <div><dt>{t('detailPlatform')}</dt><dd>{game.platforms.length
            ? game.platforms.map(platform => <span className="badge" key={platform}>{platform}</span>)
            : t('infoMissing')}</dd></div>
        </dl>
        <section className="game-summary"><h2>{t('detailSummary')}</h2><p>{game.summary?.trim() || t('infoMissing')}</p></section>
        <div className="game-companies">
          <CompanyList title={t('detailDeveloper')} companies={game.developers} />
          <CompanyList title={t('detailPublisher')} companies={game.publishers} />
          {game.supporting.length > 0 && <CompanyList title={t('detailSupporting')} companies={game.supporting} />}
        </div>
      </article>
      <GamePriceCard key={game.id} data={game.price} />
      <section className="game-latest-news" aria-labelledby="game-latest-title">
        <div className="list-summary">
          <h2 id="game-latest-title">{t('detailLatest')}</h2>
          <IconLink icon="news" label={t('detailAllNews')} href={`#/articles?gameId=${game.id}`} />
        </div>
        {game.latestNews.length ? <ul className="game-news-list">{game.latestNews.map(article => <li key={article.id}>
          <h3><a href={`#/articles/${article.id}?gameId=${game.id}`}>{article.title}</a></h3>
          <p>{article.excerpt}</p><div><span>{article.source.name}</span><time dateTime={article.publishedAt}>{formatDateTime(article.publishedAt)}</time></div>
        </li>)}</ul> : <p className="news-state">{t('detailNoNews')}</p>}
      </section>
    </>}
  </main>
}
