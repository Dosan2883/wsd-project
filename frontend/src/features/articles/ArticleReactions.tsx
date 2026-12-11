import { useEffect, useState } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'
import { useLocale } from '../../shared/i18n/LocaleContext'

type Reactions = { likeCount: number; liked: boolean }

export default function ArticleReactions({ articleId, token, onAuthFailure }: {
  articleId: number; token?: string; onAuthFailure: (failure: ApiError) => void
}) {
  const { t, formatNumber, showError } = useLocale()
  const [state, setState] = useState<Reactions | null>(null)
  const [error, setError] = useState<{ failure: ApiError; action: 'load' | 'save' } | null>(null)
  const [pending, setPending] = useState(false)
  const [revision, setRevision] = useState(0)
  const mutation = useAbortableAction()

  useEffect(() => {
    const controller = new AbortController()
    mutation.cancel()
    setPending(false)
    setState(null)
    setError(null)
    api<Reactions>(`/articles/${articleId}/reactions`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setState(result)
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (token && isAuthFailure(failure)) onAuthFailure(failure)
      else setError({ failure, action: 'load' })
    })
    return () => { controller.abort(); mutation.cancel() }
  }, [articleId, token, revision, onAuthFailure, mutation.cancel])

  async function toggle() {
    if (!token || !state) return
    const controller = mutation.start()
    if (!controller) return
    setPending(true)
    setError(null)
    try {
      const result = await api<Reactions>(`/articles/${articleId}/like`, {
        method: state.liked ? 'DELETE' : 'PUT', token, signal: controller.signal,
      })
      if (!controller.signal.aborted) setState(result)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError({ failure, action: 'save' })
    } finally {
      mutation.finish(controller)
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className="article-reactions" aria-label={t('articleReactions')}>
    {!state && !error && <p className="field-help" role="status">{t('articleLikesLoading')}</p>}
    {state && <div className="reaction-actions">
      {token ? <>
        <button className="filter-button" type="button" aria-pressed={state.liked} disabled={pending} onClick={() => void toggle()}>
          {t('articleLikes', { count: formatNumber(state.likeCount) })}
        </button>
      </> : <>
        <span className="reaction-count">{t('articleLikes', { count: formatNumber(state.likeCount) })}</span>
        <a className="text-button" href="#/login">{t('articleLikesLogin')}</a>
      </>}
    </div>}
    {error && <div>
      <p className="error" role="alert">{showError(error.failure, error.action === 'load' ? 'articleReactionsLoadError' : 'articleReactionsSaveError')}</p>
      <button className="text-button" type="button" disabled={pending} onClick={() => setRevision(value => value + 1)}>{t('articleReactionsReload')}</button>
    </div>}
  </section>
}
