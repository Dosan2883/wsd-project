import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'

type Reactions = { likeCount: number; liked: boolean; bookmarked: boolean }

export default function ArticleReactions({ articleId, token, onAuthFailure }: {
  articleId: number; token?: string; onAuthFailure: (failure: ApiError) => void
}) {
  const [state, setState] = useState<Reactions | null>(null)
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)
  const [revision, setRevision] = useState(0)
  const mutation = useRef<AbortController | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    mutation.current?.abort()
    mutation.current = null
    setPending(false)
    setState(null)
    setError('')
    api<Reactions>(`/articles/${articleId}/reactions`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setState(result)
    }).catch((failure: ApiError) => {
      if (controller.signal.aborted) return
      if (token && (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED')) onAuthFailure(failure)
      else setError(failure.message)
    })
    return () => { controller.abort(); mutation.current?.abort() }
  }, [articleId, token, revision, onAuthFailure])

  async function toggle(kind: 'like' | 'bookmark') {
    if (!token || !state || mutation.current) return
    const active = kind === 'like' ? state.liked : state.bookmarked
    const controller = new AbortController()
    mutation.current = controller
    setPending(true)
    setError('')
    try {
      const result = await api<Reactions>(`/articles/${articleId}/${kind}`, {
        method: active ? 'DELETE' : 'PUT', token, signal: controller.signal,
      })
      if (!controller.signal.aborted) setState(result)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = caught as ApiError
      if (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED') onAuthFailure(failure)
      else setError(failure.message)
    } finally {
      if (mutation.current === controller) mutation.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className="article-reactions" aria-label="뉴스 반응">
    {!state && !error && <p className="field-help" role="status">좋아요와 즐겨찾기를 불러오는 중입니다…</p>}
    {state && <div className="reaction-actions">
      {token ? <>
        <button className="filter-button" type="button" aria-pressed={state.liked} disabled={pending} onClick={() => void toggle('like')}>
          좋아요 {state.likeCount.toLocaleString('ko-KR')}
        </button>
        <button className="filter-button" type="button" aria-pressed={state.bookmarked} disabled={pending} onClick={() => void toggle('bookmark')}>
          {state.bookmarked ? '즐겨찾기 해제' : '즐겨찾기'}
        </button>
      </> : <>
        <span className="reaction-count">좋아요 {state.likeCount.toLocaleString('ko-KR')}</span>
        <a className="text-button" href="#/login">로그인 후 좋아요·즐겨찾기</a>
      </>}
    </div>}
    {error && <div>
      <p className="error" role="alert">{error}</p>
      <button className="text-button" type="button" disabled={pending} onClick={() => setRevision(value => value + 1)}>반응 새로고침</button>
    </div>}
  </section>
}
