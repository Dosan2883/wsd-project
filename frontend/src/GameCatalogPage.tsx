import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { trustedThumbnail } from './articles'
import GameBookmarkButton from './GameBookmarkButton'
import { GamePriceSummary } from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'

type CatalogGame = {
  id: number; name: string; steamAppId: number; coverUrl: string | null; genres: string[]
  releaseDate: string | null; publishedArticleCount: number; price: GamePrice; bookmarked: boolean
}
type Catalog = { items: CatalogGame[]; page: number; size: number; totalElements: number; totalPages: number }

function readRoute() {
  const url = new URL(window.location.hash.slice(1) || '/games', window.location.origin)
  const page = url.searchParams.get('page') ?? '0'
  return { page: /^\d{1,6}$/.test(page) ? Number(page) : 0, q: (url.searchParams.get('q') ?? '').slice(0, 100) }
}

export default function GameCatalogPage({ token, onAuthFailure }: { token?: string; onAuthFailure: (failure: ApiError) => void }) {
  const [route, setRoute] = useState(readRoute)
  const [query, setQuery] = useState(route.q)
  const [data, setData] = useState<Catalog | null>(null)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const update = () => setRoute(readRoute())
    window.addEventListener('hashchange', update)
    return () => window.removeEventListener('hashchange', update)
  }, [])
  useEffect(() => { setQuery(route.q) }, [route.q])

  useEffect(() => {
    const controller = new AbortController()
    setData(null); setError('')
    const params = new URLSearchParams({ page: String(route.page), size: '20', country: 'KR', q: route.q })
    api<Catalog>(`/games/catalog?${params}`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch((failure: ApiError) => {
      if (controller.signal.aborted) return
      if (token && (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED')) onAuthFailure(failure)
      else setError(failure.message)
    })
    return () => controller.abort()
  }, [route.page, route.q, token, revision, onAuthFailure])

  function listUrl(page: number, q = route.q) {
    const params = new URLSearchParams()
    if (page > 0) params.set('page', String(page))
    if (q.trim()) params.set('q', q.trim())
    return '#/games' + (params.size ? `?${params}` : '')
  }
  function search(event: FormEvent) { event.preventDefault(); window.location.hash = listUrl(0, query) }

  return <main className="news-layout game-catalog-layout">
    <div className="news-heading"><div><span className="eyebrow">게임</span><h1>관심 게임을 찾아보세요</h1><p>게임을 즐겨찾기하고 최신 뉴스와 가격을 확인하세요.</p></div></div>
    <form className="news-filters" role="search" onSubmit={search}>
      <div className="news-search"><label htmlFor="catalog-search">게임 검색</label><div><input id="catalog-search" type="search" maxLength={100} value={query} onChange={event => setQuery(event.target.value)} />
        <button className="filter-button" type="submit">검색</button></div></div>
      <a className="text-button" href="#/articles">뉴스 목록 보기 →</a>
      {token && <a className="text-button" href="#/my-page">내 관심 게임 →</a>}
    </form>
    {error ? <div className="news-state"><p className="error" role="alert">{error}</p><button className="filter-button" type="button" onClick={() => setRevision(value => value + 1)}>다시 시도</button></div>
      : !data ? <p className="news-state" role="status">게임을 불러오는 중입니다…</p> : <>
        <div className="list-summary"><h2>게임 <span>{data.totalElements}</span></h2><span>가격 기준 국가 KR</span></div>
        {data.items.length ? <ul className="game-catalog-grid">{data.items.map(game => <li className="game-catalog-card" key={game.id}>
          <a href={`#/games/${game.id}`} className="game-catalog-cover">{trustedThumbnail(game.coverUrl) ? <img src={trustedThumbnail(game.coverUrl)!} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer" onError={event => { event.currentTarget.hidden = true }} /> : <span aria-hidden="true">G.</span>}</a>
          <div className="game-catalog-content"><h3><a href={`#/games/${game.id}`}>{game.name}</a></h3>
            <p className="field-help">{game.genres.join(' · ') || '장르 정보 없음'}{game.releaseDate && ` · ${game.releaseDate}`}</p>
            <GamePriceSummary price={game.price} />
            <a className="text-button" href={`#/articles?gameId=${game.id}`}>최신 뉴스 ({game.publishedArticleCount}) →</a>
            <GameBookmarkButton gameId={game.id} bookmarked={game.bookmarked} token={token} onAuthFailure={onAuthFailure}
              onChange={bookmarked => setData(current => current && { ...current, items: current.items.map(item => item.id === game.id ? { ...item, bookmarked } : item) })} />
          </div>
        </li>)}</ul> : <div className="news-state"><p>{route.q ? '검색 결과가 없습니다.' : '등록된 게임이 없습니다.'}</p>{route.q && <a className="text-button" href="#/games">전체 게임 보기</a>}</div>}
        {(route.page > 0 || data.totalPages > 1) && <nav className="pagination" aria-label="게임 목록 페이지">
          {route.page > 0 ? <a href={listUrl(route.page - 1)}>이전</a> : <span aria-disabled="true">이전</span>}
          <span aria-current="page">{route.page + 1} / {Math.max(1, data.totalPages)}</span>
          {route.page + 1 < data.totalPages ? <a href={listUrl(route.page + 1)}>다음</a> : <span aria-disabled="true">다음</span>}
        </nav>}
      </>}
  </main>
}
