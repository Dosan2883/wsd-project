import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import { koreanDate, trustedThumbnail } from './articles'
import { GamePriceSummary } from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'
import type { PageResponse } from './api'
import Pagination from './Pagination'
import { useAbortableAction } from './useAbortableAction'

type Bookmark = {
  gameId: number; name: string; steamAppId: number; coverUrl: string | null; genres: string[]
  releaseDate: string | null; publishedArticleCount: number; price: GamePrice; bookmarkedAt: string
}
type Bookmarks = PageResponse<Bookmark>

export default function BookmarkList({ token, onAuthFailure }: {
  token: string; onAuthFailure: (failure: ApiError) => void
}) {
  const [page, setPage] = useState(0)
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<Bookmarks | null>(null)
  const [error, setError] = useState('')
  const [writeError, setWriteError] = useState('')
  const [notice, setNotice] = useState('')
  const [removing, setRemoving] = useState<number | null>(null)
  const mutation = useAbortableAction()

  useEffect(() => {
    const controller = new AbortController()
    setData(null); setError('')
    api<Bookmarks>(`/me/bookmarks?page=${page}&size=20&country=KR`, { token, signal: controller.signal }).then(result => {
      if (controller.signal.aborted) return
      if (result.items.length === 0 && page > 0) setPage(Math.max(0, result.totalPages - 1))
      else setData(result)
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '관심 게임을 불러오지 못했습니다.')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure.message)
    })
    return () => controller.abort()
  }, [token, page, revision, onAuthFailure])

  useEffect(() => mutation.cancel, [token, mutation.cancel])

  async function remove(gameId: number) {
    const controller = mutation.start()
    if (!controller) return
    setRemoving(gameId); setWriteError(''); setNotice('')
    try {
      await api(`/games/${gameId}/bookmark`, { method: 'DELETE', token, signal: controller.signal })
      if (controller.signal.aborted) return
      setNotice('게임 즐겨찾기를 해제했습니다.')
      setRevision(value => value + 1)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '즐겨찾기를 해제하지 못했습니다.')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setWriteError(failure.message)
    } finally {
      mutation.finish(controller)
      if (!controller.signal.aborted) setRemoving(null)
    }
  }

  return <main className="news-layout bookmark-layout">
    <div className="report-heading"><h1>마이페이지</h1><a className="text-button" href="#/account">내 계정</a></div>
    <div className="list-summary"><h2>관심 게임 {data && <span>{data.totalElements}</span>}</h2>
      <a className="text-button" href="#/articles?onlyBookmarkedGames=true">관심 게임 뉴스 보기 →</a></div>
    {notice && <p className="notice" role="status">{notice}</p>}
    {writeError && <p className="error" role="alert">{writeError}</p>}
    {error ? <div className="news-state"><p className="error" role="alert">{error}</p>
      <button className="filter-button" type="button" onClick={() => setRevision(value => value + 1)}>다시 시도</button></div>
      : !data ? <p className="news-state" role="status">관심 게임을 불러오는 중입니다…</p> : <>
        {data.items.length === 0 ? <div className="news-state"><p>즐겨찾기한 게임이 없습니다.</p><a className="text-button" href="#/games">게임 둘러보기</a></div>
          : <ul className="bookmark-list">{data.items.map(item => <li className="bookmark-entry" key={item.gameId}>
            <div className="bookmark-content">
              {trustedThumbnail(item.coverUrl) && <img className="bookmark-thumbnail" src={trustedThumbnail(item.coverUrl)!} alt="" loading="lazy"
                decoding="async" referrerPolicy="no-referrer" onError={event => { event.currentTarget.hidden = true }} />}
              <div>
                <h3><a href={`#/games/${item.gameId}`}>{item.name}</a></h3>
                <p className="field-help">{item.genres.join(' · ') || '장르 정보 없음'}{item.releaseDate && ` · 출시일 ${item.releaseDate}`}</p>
                <GamePriceSummary price={item.price} />
                <a className="text-button" href={`#/articles?gameId=${item.gameId}`}>최신 뉴스 보기 ({item.publishedArticleCount}) →</a>
              </div>
            </div>
            <div className="bookmark-footer">
              <span className="field-help">저장일 <time dateTime={item.bookmarkedAt}>{koreanDate(item.bookmarkedAt)}</time></span>
              <button className="filter-button" type="button" disabled={removing !== null} onClick={() => void remove(item.gameId)}>
                {removing === item.gameId ? '해제 중…' : '게임 즐겨찾기 해제'}
              </button>
            </div>
          </li>)}</ul>}
        {(page > 0 || data.totalPages > 1) && <Pagination page={page} totalPages={data.totalPages} label="즐겨찾기 페이지"
          onPageChange={setPage} disabled={removing !== null} pageLabel={current => `${current + 1} 페이지`} />}
      </>}
  </main>
}
