import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { koreanDate } from './articles'
import AdminActionForm from './AdminActionForm'
import type { ManagedUser, ResultPage } from './reports'
import { userStatuses } from './reports'

export default function UserManagement({ token, currentUserId, onAuthFailure }: {
  token: string; currentUserId: number; onAuthFailure: (failure: ApiError) => void
}) {
  const [input, setInput] = useState('')
  const [query, setQuery] = useState({ q: '', status: '', page: 0 })
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<ResultPage<ManagedUser> | null>(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [selected, setSelected] = useState<ManagedUser | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    setData(null)
    setError('')
    const params = new URLSearchParams({ page: String(query.page), size: '20', q: query.q })
    if (query.status) params.set('status', query.status)
    api<ResultPage<ManagedUser>>(`/admin/users?${params}`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch((failure: ApiError) => {
      if (controller.signal.aborted) return
      if (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED') onAuthFailure(failure)
      else setError(failure.message)
    })
    return () => controller.abort()
  }, [query, revision, token, onAuthFailure])

  function refresh() { setSelected(null); setRevision(value => value + 1) }
  function search(event: FormEvent) {
    event.preventDefault()
    setSelected(null)
    setQuery({ ...query, q: input.trim(), page: 0 })
  }

  return <main className="news-layout report-layout">
    <div className="report-heading"><h1>회원 관리</h1><a href="#/moderation-actions" className="filter-button">처리 이력</a></div>
    <form className="user-search" role="search" aria-label="회원 검색" onSubmit={search}>
      <label htmlFor="user-email-search">이메일 검색</label>
      <div className="steam-picker-search">
        <input id="user-email-search" type="search" value={input} maxLength={100} onChange={event => setInput(event.target.value)} />
        <button className="filter-button" type="submit">회원 검색</button>
      </div>
      <label htmlFor="user-status-filter">회원 상태</label>
      <select id="user-status-filter" value={query.status} onChange={event => {
        setSelected(null)
        setQuery({ ...query, status: event.target.value, page: 0 })
      }}>
        <option value="">전체 상태</option>
        <option value="ACTIVE">활성</option>
        <option value="SUSPENDED">정지</option>
      </select>
    </form>
    {notice && <p className="notice" role="status">{notice}</p>}
    {error ? <div className="news-state"><p className="error" role="alert">{error}</p>
      <button className="filter-button" type="button" onClick={refresh}>다시 시도</button></div>
      : !data ? <p className="news-state" role="status">회원 목록을 불러오는 중입니다…</p> : <>
        <ul className="report-list">{data.items.map(user => <li className="report-entry" key={user.id}>
          <h2>{user.email}</h2>
          <p>회원 #{user.id} · {user.role === 'ADMIN' ? '관리자' : '일반 회원'} · {userStatuses[user.status]}{user.id === currentUserId && ' · 내 계정'}</p>
          {user.suspensionReason && <p className="report-text">정지 사유 · {user.suspensionReason}</p>}
          {user.suspendedAt && <p>정지 일시 · {koreanDate(user.suspendedAt)}</p>}
          {selected?.id === user.id ? <AdminActionForm key={`${user.id}:${user.version}`} token={token}
            path={`/admin/users/${user.id}/${user.status === 'ACTIVE' ? 'suspend' : 'restore'}`}
            version={user.version} label={user.status === 'ACTIVE' ? '회원 정지' : '정지 해제'}
            maxLength={user.status === 'ACTIVE' ? 500 : 1000} onAuthFailure={onAuthFailure}
            onComplete={() => { setNotice(user.status === 'ACTIVE' ? '회원이 정지되었습니다.' : '회원 정지가 해제되었습니다.'); refresh() }}
            onCancel={() => setSelected(null)} onRefresh={refresh} />
            : user.id !== currentUserId && <button className="filter-button" type="button" onClick={() => { setSelected(user); setNotice('') }}>
              {user.status === 'ACTIVE' ? '회원 정지' : '정지 해제'}
            </button>}
        </li>)}</ul>
        {data.items.length === 0 && <p className="news-state">이 페이지에 표시할 회원이 없습니다.</p>}
        {(query.page > 0 || data.totalPages > 1) && <nav className="pagination" aria-label="회원 목록 페이지">
          <button className="filter-button" type="button" disabled={query.page === 0} onClick={() => { setSelected(null); setQuery({ ...query, page: query.page - 1 }) }}>이전</button>
          <span aria-current="page">{query.page + 1} 페이지</span>
          <button className="filter-button" type="button" disabled={query.page + 1 >= data.totalPages} onClick={() => { setSelected(null); setQuery({ ...query, page: query.page + 1 }) }}>다음</button>
        </nav>}
      </>}
  </main>
}
