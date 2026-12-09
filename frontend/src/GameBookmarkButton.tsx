import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'

export default function GameBookmarkButton({ gameId, bookmarked, token, onAuthFailure, onChange }: {
  gameId: number; bookmarked: boolean; token?: string; onAuthFailure: (failure: ApiError) => void
  onChange?: (bookmarked: boolean) => void
}) {
  const [active, setActive] = useState(bookmarked)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const mutation = useRef<AbortController | null>(null)

  useEffect(() => {
    setActive(bookmarked); setPending(false); setError('')
    mutation.current = null
    return () => { mutation.current?.abort(); mutation.current = null }
  }, [gameId, bookmarked, token])

  async function toggle() {
    if (!token || mutation.current) return
    const controller = new AbortController()
    mutation.current = controller
    setPending(true); setError('')
    try {
      const result = await api<{ gameId: number; bookmarked: boolean }>(`/games/${gameId}/bookmark`, {
        method: active ? 'DELETE' : 'PUT', token, signal: controller.signal,
      })
      if (!controller.signal.aborted) { setActive(result.bookmarked); onChange?.(result.bookmarked) }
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

  return <div className="game-bookmark-action">
    {token ? <button className="filter-button" type="button" aria-pressed={active} disabled={pending} onClick={() => void toggle()}>
      {pending ? '저장 중…' : active ? '게임 즐겨찾기 해제' : '게임 즐겨찾기'}
    </button> : <a className="text-button" href="#/login">로그인 후 게임 즐겨찾기</a>}
    {error && <p className="error" role="alert">{error}</p>}
  </div>
}
