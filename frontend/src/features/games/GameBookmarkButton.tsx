import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { IconButton } from '../../shared/components/IconAction'

export default function GameBookmarkButton({ gameId, bookmarked, token, onAuthFailure, onChange }: {
  gameId: number; bookmarked: boolean; token?: string; onAuthFailure: (failure: ApiError) => void
  onChange?: (bookmarked: boolean) => void
}) {
  const { t, showError } = useLocale()
  const [active, setActive] = useState(bookmarked)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const mutation = useAbortableAction()

  useEffect(() => {
    setActive(bookmarked); setPending(false); setError(null)
    mutation.cancel()
    return mutation.cancel
  }, [gameId, bookmarked, token, mutation.cancel])

  async function toggle() {
    if (!token) return
    const controller = mutation.start()
    if (!controller) return
    setPending(true); setError(null)
    try {
      const result = await api<{ gameId: number; bookmarked: boolean }>(`/games/${gameId}/bookmark`, {
        method: active ? 'DELETE' : 'PUT', token, signal: controller.signal,
      })
      if (!controller.signal.aborted) { setActive(result.bookmarked); onChange?.(result.bookmarked) }
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    } finally {
      mutation.finish(controller)
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <div className="game-bookmark-action">
    {token ? <IconButton className="filter-button bookmark-toggle" icon="star" filled={active} busy={pending}
      aria-pressed={active} disabled={pending}
      label={t(pending ? 'bookmarkSaving' : active ? 'bookmarkRemove' : 'bookmarkAdd')} onClick={() => void toggle()} />
      : <a className="text-button" href="#/login">{t('bookmarkLogin')}</a>}
    {error && <p className="error" role="alert">{showError(error, 'bookmarkSaveError')}</p>}
  </div>
}
