import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { koreanDate, trustedThumbnail } from './articles'
import type { Game } from './articles'

type Bookmark = {
  articleId: number; createdAt: string; available: boolean; title: string | null; excerpt: string | null
  thumbnailUrl: string | null; game: Game | null; source: { code: string; name: string } | null; publishedAt: string | null
}
type Bookmarks = { items: Bookmark[]; page: number; size: number; totalElements: number; totalPages: number }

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
  const mutation = useRef<AbortController | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    setData(null)
    setError('')
    api<Bookmarks>(`/me/bookmarks?page=${page}&size=20`, { token, signal: controller.signal }).then(result => {
      if (controller.signal.aborted) return
      if (result.items.length === 0 && page > 0) setPage(page - 1)
      else setData(result)
    }).catch((failure: ApiError) => {
      if (controller.signal.aborted) return
      if (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED') onAuthFailure(failure)
      else setError(failure.message)
    })
    return () => controller.abort()
  }, [token, page, revision, onAuthFailure])

  useEffect(() => () => mutation.current?.abort(), [token])

  async function remove(articleId: number) {
    if (mutation.current) return
    const controller = new AbortController()
    mutation.current = controller
    setRemoving(articleId)
    setWriteError('')
    setNotice('')
    try {
      await api(`/articles/${articleId}/bookmark`, { method: 'DELETE', token, signal: controller.signal })
      if (controller.signal.aborted) return
      setNotice('즐겨찾기를 해제했습니다.')
      setRevision(value => value + 1)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = caught as ApiError
      if (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED') onAuthFailure(failure)
      else setWriteError(failure.message)
    } finally {
      if (mutation.current === controller) mutation.current = null
      if (!controller.signal.aborted) setRemoving(null)
    }
  }

  return <main className="news-layout bookmark-layout">
    <div className="report-heading"><h1>마이페이지</h1><a className="text-button" href="#/account">내 계정</a></div>
    <div className="list-summary"><h2>즐겨찾기 {data && <span>{data.totalElements}</span>}</h2></div>
    {notice && <p className="notice" role="status">{notice}</p>}
    {writeError && <p className="error" role="alert">{writeError}</p>}
    {error ? <div className="news-state"><p className="error" role="alert">{error}</p>
      <button className="filter-button" type="button" onClick={() => setRevision(value => value + 1)}>다시 시도</button></div>
      : !data ? <p className="news-state" role="status">즐겨찾기를 불러오는 중입니다…</p> : <>
        {data.items.length === 0 ? <div className="news-state"><p>즐겨찾기한 뉴스가 없습니다.</p><a className="text-button" href="#/articles">뉴스 둘러보기</a></div>
          : <ul className="bookmark-list">{data.items.map(item => <li className="bookmark-entry" key={item.articleId}>
            {item.available ? <div className="bookmark-content">
              {trustedThumbnail(item.thumbnailUrl) && <img className="bookmark-thumbnail" src={trustedThumbnail(item.thumbnailUrl)!} alt="" loading="lazy"
                decoding="async" referrerPolicy="no-referrer" onError={event => { event.currentTarget.hidden = true }} />}
              <div>
                <p className="field-help">{item.game?.name ?? '미분류'}{item.source && ` · ${item.source.name}`}</p>
                <h3><a href={`#/articles/${item.articleId}`}>{item.title}</a></h3>
                {item.excerpt && <p className="bookmark-excerpt">{item.excerpt}</p>}
                {item.publishedAt && <time className="field-help" dateTime={item.publishedAt}>{koreanDate(item.publishedAt)}</time>}
              </div>
            </div> : <p className="bookmark-unavailable">관리자 조치로 열람할 수 없는 뉴스입니다</p>}
            <div className="bookmark-footer">
              <span className="field-help">저장일 <time dateTime={item.createdAt}>{koreanDate(item.createdAt)}</time></span>
              <button className="filter-button" type="button" disabled={removing !== null} onClick={() => void remove(item.articleId)}>
                {removing === item.articleId ? '해제 중…' : '즐겨찾기 해제'}
              </button>
            </div>
          </li>)}</ul>}
        {(page > 0 || data.totalPages > 1) && <nav className="pagination" aria-label="즐겨찾기 페이지">
          <button className="filter-button" type="button" disabled={removing !== null || page === 0} onClick={() => setPage(page - 1)}>이전</button>
          <span aria-current="page">{page + 1} 페이지</span>
          <button className="filter-button" type="button" disabled={removing !== null || page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>다음</button>
        </nav>}
      </>}
  </main>
}
