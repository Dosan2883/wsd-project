import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import type { ArticleSummary, Game } from './articles'
import { koreanDate, safeHttpsLink, trustedThumbnail } from './articles'
import GamePriceCard from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'
import GameBookmarkButton from './GameBookmarkButton'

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
  return window.location.hash.slice(1).split('?')[0].match(/^\/games\/([1-9]\d{0,18})$/)?.[1] ?? null
}

const ignoreAuthFailure = () => {}

function CompanyList({ title, companies }: { title: string; companies: Company[] }) {
  return <section className="game-company-group"><h3>{title}</h3>{companies.length ? <ul>{companies.map((company, index) => {
    const link = safeHttpsLink(company.websiteUrl)
    return <li key={`${company.name}-${index}`}>{link ? <a href={link} target="_blank" rel="noopener noreferrer">{company.name} ↗</a> : company.name}</li>
  })}</ul> : <p>정보 없음</p>}</section>
}

export default function GameDetailPage({ token, onAuthFailure = ignoreAuthFailure }: { token?: string; onAuthFailure?: (failure: ApiError) => void }) {
  const [gameId, setGameId] = useState(readGameId)
  const [game, setGame] = useState<GameDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiError | null>(null)
  const [retry, setRetry] = useState(0)
  const [failedCover, setFailedCover] = useState<string | null>(null)
  const request = useRef<AbortController | null>(null)

  useEffect(() => {
    const update = () => {
      const nextId = readGameId()
      if (nextId !== gameId) request.current?.abort()
      setGameId(nextId)
    }
    window.addEventListener('hashchange', update)
    return () => window.removeEventListener('hashchange', update)
  }, [gameId])

  useEffect(() => {
    const controller = new AbortController()
    request.current = controller
    setLoading(true); setError(null); setGame(null); setFailedCover(null)
    async function load() {
      try {
        if (!gameId) throw new ApiError(404, 'GAME_NOT_FOUND', '게임을 찾을 수 없습니다.')
        const result = await api<GameDetail>(`/games/${gameId}?country=KR`, { token, signal: controller.signal })
        if (!controller.signal.aborted) setGame(result)
      } catch (caught) {
        if (controller.signal.aborted) return
        const failure = caught as ApiError
        if (token && (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED')) onAuthFailure(failure)
        else setError(failure)
      } finally { if (!controller.signal.aborted) setLoading(false) }
    }
    void load()
    return () => controller.abort()
  }, [gameId, retry, token, onAuthFailure])

  const cover = trustedThumbnail(game?.coverUrl)
  const hasMetadata = game?.metadataSource === 'IGDB' || game?.metadataSource === 'STEAM'
  const officialLink = safeHttpsLink(game?.officialUrl)
  const storeLink = game && Number.isInteger(game.steamAppId) && game.steamAppId > 0 && game.steamAppId <= 4294967295
    ? `https://store.steampowered.com/app/${game.steamAppId}/` : null
  return <main className="news-layout game-detail-layout">
    <a href="#/articles" className="back-to-list">← 글 목록으로</a>
    <a href="#/games" className="text-button">게임 둘러보기</a>
    {loading && <p className="news-state news-loading" role="status"><span className="news-spinner" aria-hidden="true" />게임 정보를 불러오는 중입니다…</p>}
    {error && <section className="news-state">
      <h1>{error.status === 404 ? '게임을 찾을 수 없습니다' : '게임 정보를 불러오지 못했습니다'}</h1>
      <p className="error" role="alert">{error.message}</p>
      {error.status !== 404 && <button className="filter-button" onClick={() => setRetry(value => value + 1)}>다시 시도</button>}
    </section>}
    {!loading && game && <>
      <article className="game-detail-card">
        <header className="game-detail-header">
          {cover && failedCover !== cover ? <img className="game-cover" src={cover} alt={`${game.name} 커버`} referrerPolicy="no-referrer" decoding="async" onError={() => setFailedCover(cover)} />
            : <div className="game-cover game-cover-placeholder" role="img" aria-label="게임 커버 이미지 없음"><span aria-hidden="true">G.</span><span>커버 정보 없음</span></div>}
          <div className="game-detail-heading"><span className="eyebrow">게임 정보</span><h1>{game.name}</h1>
            <GameBookmarkButton gameId={game.id} bookmarked={game.bookmarked} token={token} onAuthFailure={onAuthFailure}
              onChange={bookmarked => setGame(current => current?.id === game.id ? { ...current, bookmarked } : current)} />
            {!hasMetadata && (game.syncStatus === 'PENDING' || game.syncStatus === 'UNMAPPED') && <p className="notice">아직 상세 게임 정보가 연결되지 않았습니다.</p>}
            {!hasMetadata && game.syncStatus === 'FAILED' && <p className="notice">상세 게임 정보를 갱신하지 못했습니다. 현재 저장된 정보를 표시합니다.</p>}
            <div className="game-external-links">
              {storeLink && <a className="filter-button" href={storeLink} target="_blank" rel="noopener noreferrer">Steam 스토어 ↗</a>}
              {officialLink && <a className="filter-button" href={officialLink} target="_blank" rel="noopener noreferrer">공식 웹사이트 ↗</a>}
            </div>
            {game.syncedAt && Number.isFinite(Date.parse(game.syncedAt)) && <p className="game-updated">정보 갱신: <time dateTime={game.syncedAt}>{koreanDate(game.syncedAt)}</time> (한국 시간)</p>}
          </div>
        </header>
        <dl className="game-metadata">
          <div><dt>출시일</dt><dd>{game.releaseDate ? <time dateTime={game.releaseDate}>{game.releaseDate}</time> : '정보 없음'}</dd></div>
          <div><dt>장르</dt><dd>{game.genres.length ? game.genres.map(genre => <span className="badge" key={genre}>{genre}</span>) : '정보 없음'}</dd></div>
          <div><dt>플랫폼</dt><dd>{game.platforms.length ? game.platforms.map(platform => <span className="badge" key={platform}>{platform}</span>) : '정보 없음'}</dd></div>
        </dl>
        <section className="game-summary"><h2>게임 소개</h2><p>{game.summary?.trim() || '정보 없음'}</p></section>
        <div className="game-companies">
          <CompanyList title="개발사" companies={game.developers} />
          <CompanyList title="배급사" companies={game.publishers} />
          {game.supporting.length > 0 && <CompanyList title="제작 지원" companies={game.supporting} />}
        </div>
      </article>
      <GamePriceCard key={game.id} gameId={game.id} data={game.price} />
      <section className="game-latest-news" aria-labelledby="game-latest-title">
        <div className="list-summary"><h2 id="game-latest-title">최신 공개 뉴스</h2><a className="text-button" href={`#/articles?gameId=${game.id}`}>이 게임의 전체 뉴스 보기 →</a></div>
        {game.latestNews.length ? <ul className="game-news-list">{game.latestNews.map(article => <li key={article.id}>
          <h3><a href={`#/articles/${article.id}?gameId=${game.id}`}>{article.title}</a></h3>
          <p>{article.excerpt}</p><div><span>{article.source.name}</span><time dateTime={article.publishedAt}>{koreanDate(article.publishedAt)}</time></div>
        </li>)}</ul> : <p className="news-state">아직 이 게임의 공개 뉴스가 없습니다.</p>}
      </section>
    </>}
  </main>
}
