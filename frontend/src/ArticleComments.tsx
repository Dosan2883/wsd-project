import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { koreanDate } from './articles'
import ReportForm from './ReportForm'
import type { ResultPage } from './reports'

type Comment = {
  id: number; authorId: number | null; body: string | null; status: 'ACTIVE' | 'DELETED' | 'HIDDEN'
  mine: boolean; version: number; createdAt: string; updatedAt: string
}

export default function ArticleComments({ articleId, token, onAuthFailure }: {
  articleId: number; token?: string; onAuthFailure: (failure: ApiError) => void
}) {
  const headingId = useId()
  const path = `/articles/${articleId}/comments`
  const [page, setPage] = useState(0)
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<ResultPage<Comment> | null>(null)
  const [loadError, setLoadError] = useState('')
  const [writeError, setWriteError] = useState('')
  const [notice, setNotice] = useState('')
  const [draft, setDraft] = useState('')
  const [edit, setEdit] = useState<{ id: number; body: string } | null>(null)
  const [deletion, setDeletion] = useState<number | null>(null)
  const [pending, setPending] = useState(false)
  const mutation = useRef<AbortController | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    setData(null)
    setLoadError('')
    api<ResultPage<Comment>>(`${path}?page=${page}`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch((failure: ApiError) => {
      if (controller.signal.aborted) return
      if (token && (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED')) onAuthFailure(failure)
      else setLoadError(failure.message)
    })
    return () => controller.abort()
  }, [path, page, revision, token, onAuthFailure])

  useEffect(() => () => mutation.current?.abort(), [])

  async function save(method: 'POST' | 'PATCH' | 'DELETE', endpoint: string, body?: Record<string, unknown>) {
    if (!token || mutation.current) return
    const controller = new AbortController()
    mutation.current = controller
    setPending(true); setWriteError(''); setNotice('')
    try {
      await api(endpoint, { method, token, signal: controller.signal, body })
      if (controller.signal.aborted) return
      if (method === 'POST') { setPage(0); setDraft('') }
      setEdit(null); setDeletion(null)
      setNotice({ POST: '댓글이 등록되었습니다.', PATCH: '댓글이 수정되었습니다.', DELETE: '댓글이 삭제되었습니다.' }[method])
      setRevision(value => value + 1)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = caught as ApiError
      if (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED') onAuthFailure(failure)
      else {
        setWriteError(failure.message)
        if (failure.status === 409 || failure.status === 404) {
          setEdit(null); setDeletion(null); setRevision(value => value + 1)
        }
      }
    } finally {
      mutation.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  function create(event: FormEvent) {
    event.preventDefault()
    if (draft.trim()) void save('POST', path, { body: draft })
  }

  return <section className="comments" aria-labelledby={headingId}>
    <h2 id={headingId}>댓글</h2>
    {token ? <form className="report-form" onSubmit={create}>
      <label htmlFor={`${headingId}-draft`}>댓글 내용</label>
      <textarea id={`${headingId}-draft`} maxLength={1000} rows={3} required value={draft} onChange={event => setDraft(event.target.value)} disabled={pending} />
      <button className="filter-button" type="submit" disabled={pending || !draft.trim()}>댓글 등록</button>
    </form> : <a className="text-button" href="#/login">로그인 후 댓글 작성</a>}
    {writeError && <p role="alert" className="error">{writeError}</p>}
    {notice && <p role="status" className="notice">{notice}</p>}
    {loadError ? <div><p role="alert" className="error">{loadError}</p><button type="button" className="filter-button" onClick={() => setRevision(value => value + 1)}>댓글 다시 불러오기</button></div>
      : !data ? <p role="status" className="field-help">댓글을 불러오는 중입니다…</p> : <>
        {data.items.length === 0 && <p className="field-help">표시할 댓글이 없습니다.</p>}
        <ul className="comment-list">{data.items.map(comment => <li key={comment.id}>
          {comment.status !== 'ACTIVE' ? <p className="comment-masked">{comment.status === 'HIDDEN' ? '관리자가 숨긴 댓글입니다.' : '삭제된 댓글입니다.'}</p> : <>
            <p className="comment-meta">{comment.mine ? '내 댓글' : `회원 #${comment.authorId}`} · <time dateTime={comment.createdAt}>{koreanDate(comment.createdAt)}</time>
              {comment.updatedAt !== comment.createdAt && ' · 수정됨'}</p>
            {edit?.id === comment.id ? <form className="report-form" onSubmit={event => {
              event.preventDefault()
              if (edit.body.trim()) void save('PATCH', `/comments/${comment.id}`, { body: edit.body, version: comment.version })
            }}>
              <label htmlFor={`${headingId}-edit`}>댓글 수정 내용</label>
              <textarea id={`${headingId}-edit`} maxLength={1000} rows={3} required value={edit.body} onChange={event => setEdit({ id: comment.id, body: event.target.value })} disabled={pending} />
              <div className="comment-actions"><button className="filter-button" type="submit" disabled={pending || !edit.body.trim()}>수정 저장</button>
                <button className="text-button" type="button" disabled={pending} onClick={() => setEdit(null)}>취소</button></div>
            </form> : <p className="comment-body">{comment.body}</p>}
            {comment.mine && edit?.id !== comment.id && <div className="comment-actions">
              {deletion === comment.id ? <>
                <p className="field-help">삭제한 댓글은 복구할 수 없습니다.</p>
                <button className="filter-button" type="button" disabled={pending} onClick={() => void save('DELETE', `/comments/${comment.id}?version=${comment.version}`)}>삭제 확인</button>
                <button className="text-button" type="button" disabled={pending} onClick={() => setDeletion(null)}>취소</button>
              </> : <>
                <button className="text-button" type="button" disabled={pending} onClick={() => { setEdit({ id: comment.id, body: comment.body ?? '' }); setDeletion(null) }}>수정</button>
                <button className="text-button" type="button" disabled={pending} onClick={() => { setDeletion(comment.id); setEdit(null) }}>삭제</button>
              </>}
            </div>}
            {token && !comment.mine && comment.authorId !== null && <div className="comment-actions comment-reports">
              <ReportForm id={comment.id} token={token} targetType="COMMENT" onAuthFailure={onAuthFailure} />
              <ReportForm id={comment.authorId} token={token} targetType="USER" evidenceCommentId={comment.id} onAuthFailure={onAuthFailure} />
            </div>}
          </>}
        </li>)}</ul>
        {(page > 0 || data.totalPages > 1) && <nav className="pagination" aria-label="댓글 페이지">
          <button type="button" className="filter-button" disabled={pending || page === 0} onClick={() => { setPage(page - 1); setEdit(null); setDeletion(null) }}>이전 댓글</button>
          <span aria-current="page">{page + 1} 페이지</span>
          <button type="button" className="filter-button" disabled={pending || page + 1 >= data.totalPages} onClick={() => { setPage(page + 1); setEdit(null); setDeletion(null) }}>다음 댓글</button>
        </nav>}
      </>}
  </section>
}
