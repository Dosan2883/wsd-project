import { useEffect, useId, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { IconButton } from '../../shared/components/IconAction'
import Pagination from '../../shared/components/Pagination'
import ReportForm from '../reports/ReportForm'
import type { ResultPage } from '../../shared/reports'
import { useAbortableAction } from '../../shared/hooks/useAbortableAction'

type Comment = {
  id: number; authorId: number | null; body: string | null; status: 'ACTIVE' | 'DELETED' | 'HIDDEN'
  mine: boolean; version: number; createdAt: string; updatedAt: string
}

const savedComment = { POST: 'commentCreated', PATCH: 'commentUpdated', DELETE: 'commentDeleted' } as const

export default function ArticleComments({ articleId, token, onAuthFailure }: {
  articleId: number; token?: string; onAuthFailure: (failure: ApiError) => void
}) {
  const { t, formatDateTime, formatNumber, showError } = useLocale()
  const headingId = useId()
  const path = `/articles/${articleId}/comments`
  const [page, setPage] = useState(0)
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<ResultPage<Comment> | null>(null)
  const [loadError, setLoadError] = useState<ApiError | null>(null)
  const [writeError, setWriteError] = useState<ApiError | null>(null)
  const [notice, setNotice] = useState<keyof typeof savedComment | null>(null)
  const [draft, setDraft] = useState('')
  const [edit, setEdit] = useState<{ id: number; body: string } | null>(null)
  const [deletion, setDeletion] = useState<number | null>(null)
  const [pending, setPending] = useState(false)
  const mutation = useAbortableAction()

  useEffect(() => {
    const controller = new AbortController()
    setData(null)
    setLoadError(null)
    api<ResultPage<Comment>>(`${path}?page=${page}`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (token && isAuthFailure(failure)) onAuthFailure(failure)
      else setLoadError(failure)
    })
    return () => controller.abort()
  }, [path, page, revision, token, onAuthFailure])

  useEffect(() => mutation.cancel, [articleId, token, mutation.cancel])

  async function save(method: 'POST' | 'PATCH' | 'DELETE', endpoint: string, body?: Record<string, unknown>) {
    if (!token) return
    const controller = mutation.start()
    if (!controller) return
    setPending(true); setWriteError(null); setNotice(null)
    try {
      await api(endpoint, { method, token, signal: controller.signal, body })
      if (controller.signal.aborted) return
      if (method === 'POST') { setPage(0); setDraft('') }
      setEdit(null); setDeletion(null)
      setNotice(method)
      setRevision(value => value + 1)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else {
        setWriteError(failure)
        if (failure.status === 409 || failure.status === 404) {
          setEdit(null); setDeletion(null); setRevision(value => value + 1)
        }
      }
    } finally {
      mutation.finish(controller)
      if (!controller.signal.aborted) setPending(false)
    }
  }

  function create(event: FormEvent) {
    event.preventDefault()
    if (draft.trim()) void save('POST', path, { body: draft })
  }

  return <section className="comments" aria-labelledby={headingId}>
    <h2 id={headingId}>{t('commentsHeading')}</h2>
    {token ? <form className="report-form" onSubmit={create}>
      <label htmlFor={`${headingId}-draft`}>{t('commentContent')}</label>
      <textarea id={`${headingId}-draft`} maxLength={1000} rows={3} required value={draft} onChange={event => setDraft(event.target.value)} disabled={pending} />
      <IconButton icon="send" busy={pending} type="submit" label={t('commentSubmit')} disabled={pending || !draft.trim()} />
    </form> : <a className="text-button" href="#/login">{t('commentLogin')}</a>}
    {writeError && <p role="alert" className="error">{showError(writeError, 'commentWriteError')}</p>}
    {notice && <p role="status" className="notice">{t(savedComment[notice])}</p>}
    {loadError ? <div><p role="alert" className="error">{showError(loadError, 'commentLoadError')}</p><IconButton icon="refresh" label={t('commentReload')} onClick={() => setRevision(value => value + 1)} /></div>
      : !data ? <p role="status" className="field-help">{t('commentLoading')}</p> : <>
        {data.items.length === 0 && <p className="field-help">{t('commentsEmpty')}</p>}
        <ul className="comment-list">{data.items.map(comment => <li key={comment.id}>
          {comment.status !== 'ACTIVE' ? <p className="comment-masked">{t(comment.status === 'HIDDEN' ? 'commentHidden' : 'commentRemoved')}</p> : <>
            <div className="meta-chips comment-meta">
              <span>{comment.mine ? t('commentMine') : t('commentMember', { id: comment.authorId ?? '' })}</span>
              <time dateTime={comment.createdAt}>{formatDateTime(comment.createdAt)}</time>
              {comment.updatedAt !== comment.createdAt && <span>{t('commentEdited')}</span>}
            </div>
            {edit?.id === comment.id ? <form className="report-form" onSubmit={event => {
              event.preventDefault()
              if (edit.body.trim()) void save('PATCH', `/comments/${comment.id}`, { body: edit.body, version: comment.version })
            }}>
              <label htmlFor={`${headingId}-edit`}>{t('commentEditContent')}</label>
              <textarea id={`${headingId}-edit`} maxLength={1000} rows={3} required value={edit.body} onChange={event => setEdit({ id: comment.id, body: event.target.value })} disabled={pending} />
              <div className="comment-actions">
                <IconButton icon="check" busy={pending} type="submit" label={t('commentSaveEdit')} disabled={pending || !edit.body.trim()} />
                <IconButton className="text-button" icon="close" label={t('commentCancel')} disabled={pending} onClick={() => setEdit(null)} />
              </div>
            </form> : <p className="comment-body">{comment.body}</p>}
            {comment.mine && edit?.id !== comment.id && <div className="comment-actions">
              {deletion === comment.id ? <>
                <p className="field-help">{t('commentDeleteWarning')}</p>
                <IconButton className="filter-button danger-button" icon="trash" busy={pending} label={t('commentConfirmDelete')} disabled={pending} onClick={() => void save('DELETE', `/comments/${comment.id}?version=${comment.version}`)} />
                <IconButton className="text-button" icon="close" label={t('commentCancel')} disabled={pending} onClick={() => setDeletion(null)} />
              </> : <>
                <IconButton className="text-button" icon="pencil" label={t('commentEdit')} disabled={pending} onClick={() => { setEdit({ id: comment.id, body: comment.body ?? '' }); setDeletion(null) }} />
                <IconButton className="text-button" icon="trash" label={t('commentDelete')} disabled={pending} onClick={() => { setDeletion(comment.id); setEdit(null) }} />
              </>}
            </div>}
            {token && !comment.mine && comment.authorId !== null && <div className="comment-actions comment-reports">
              <ReportForm id={comment.id} token={token} targetType="COMMENT" onAuthFailure={onAuthFailure} />
              <ReportForm id={comment.authorId} token={token} targetType="USER" evidenceCommentId={comment.id} onAuthFailure={onAuthFailure} />
            </div>}
          </>}
        </li>)}</ul>
        {(page > 0 || data.totalPages > 1) && <Pagination page={page} totalPages={data.totalPages} label={t('commentsPagination')}
          onPageChange={nextPage => { setPage(nextPage); setEdit(null); setDeletion(null) }} disabled={pending}
          pageLabel={current => t('paginationPage', { page: formatNumber(current + 1) })} previousLabel={t('commentsPrevious')} nextLabel={t('commentsNext')} />}
      </>}
  </section>
}
