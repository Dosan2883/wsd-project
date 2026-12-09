import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import { useAbortableAction } from './useAbortableAction'

export default function GameBookmarkButton({ gameId, bookmarked, token, onAuthFailure, onChange }: {
  gameId: number; bookmarked: boolean; token?: string; onAuthFailure: (failure: ApiError) => void
  onChange?: (bookmarked: boolean) => void
}) {
  const [active, setActive] = useState(bookmarked)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const mutation = useAbortableAction()

  useEffect(() => {
    setActive(bookmarked); setPending(false); setError('')
    mutation.cancel()
    return mutation.cancel
  }, [gameId, bookmarked, token, mutation.cancel])

  async function toggle() {
    if (!token) return
    const controller = mutation.start()
    if (!controller) return
    setPending(true); setError('')
    try {
      const result = await api<{ gameId: number; bookmarked: boolean }>(`/games/${gameId}/bookmark`, {
        method: active ? 'DELETE' : 'PUT', token, signal: controller.signal,
      })
      if (!controller.signal.aborted) { setActive(result.bookmarked); onChange?.(result.bookmarked) }
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '게임 즐겨찾기를 저장하지 못했습니다.')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure.message)
    } finally {
      mutation.finish(controller)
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
