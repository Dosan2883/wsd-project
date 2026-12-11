import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import AdminActionForm from './AdminActionForm'
import type { ManagedUser, ResultPage } from '../../shared/reports'
import { userStatuses } from '../../shared/reports'
import Pagination from '../../shared/components/Pagination'

export default function UserManagement({ token, currentUserId, onAuthFailure }: {
  token: string; currentUserId: number; onAuthFailure: (failure: ApiError) => void
}) {
  const { t, formatDateTime, formatNumber, showError } = useLocale()
  const [input, setInput] = useState('')
  const [query, setQuery] = useState({ q: '', status: '', page: 0 })
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<ResultPage<ManagedUser> | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [notice, setNotice] = useState<'adminUserSuspended' | 'adminUserRestored' | null>(null)
  const [selected, setSelected] = useState<ManagedUser | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    setData(null)
    setError(null)
    const params = new URLSearchParams({ page: String(query.page), size: '20', q: query.q })
    if (query.status) params.set('status', query.status)
    api<ResultPage<ManagedUser>>(`/admin/users?${params}`, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch(caught => {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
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
    <div className="report-heading"><h1>{t('adminUsers')}</h1><a href="#/moderation-actions" className="filter-button">{t('adminHistory')}</a></div>
    <form className="user-search" role="search" aria-label={t('adminUserSearch')} onSubmit={search}>
      <label htmlFor="user-email-search">{t('adminEmailSearch')}</label>
      <div className="steam-picker-search">
        <input id="user-email-search" type="search" value={input} maxLength={100} onChange={event => setInput(event.target.value)} />
        <button className="filter-button" type="submit">{t('adminUserSearch')}</button>
      </div>
      <label htmlFor="user-status-filter">{t('adminUserStatus')}</label>
      <select id="user-status-filter" value={query.status} onChange={event => {
        setSelected(null)
        setQuery({ ...query, status: event.target.value, page: 0 })
      }}>
        <option value="">{t('adminAllStatuses')}</option>
        <option value="ACTIVE">{t('accountActive')}</option>
        <option value="SUSPENDED">{t('accountSuspended')}</option>
      </select>
    </form>
    {notice && <p className="notice" role="status">{t(notice)}</p>}
    {error ? <div className="news-state"><p className="error" role="alert">{showError(error, 'adminUsersError')}</p>
      <button className="filter-button" type="button" onClick={refresh}>{t('adminRetry')}</button></div>
      : !data ? <p className="news-state" role="status">{t('adminUsersLoading')}</p> : <>
        <ul className="report-list">{data.items.map(user => <li className="report-entry" key={user.id}>
          <h2>{user.email}</h2>
          <p>{t('adminUserId', { id: user.id })} · {t(user.role === 'ADMIN' ? 'accountAdmin' : 'accountMember')} · {t(userStatuses[user.status])}{user.id === currentUserId && ` · ${t('accountTitle')}`}</p>
          {user.suspensionReason && <p className="report-text">{t('adminSuspensionReason', { reason: user.suspensionReason })}</p>}
          {user.suspendedAt && <p>{t('adminSuspensionDate', { date: formatDateTime(user.suspendedAt) })}</p>}
          {selected?.id === user.id ? <AdminActionForm key={`${user.id}:${user.version}`} token={token}
            path={`/admin/users/${user.id}/${user.status === 'ACTIVE' ? 'suspend' : 'restore'}`}
            version={user.version} label={t(user.status === 'ACTIVE' ? 'adminUserSuspend' : 'adminUserRestore')}
            maxLength={user.status === 'ACTIVE' ? 500 : 1000} onAuthFailure={onAuthFailure}
            onComplete={() => { setNotice(user.status === 'ACTIVE' ? 'adminUserSuspended' : 'adminUserRestored'); refresh() }}
            onCancel={() => setSelected(null)} onRefresh={refresh} />
            : user.id !== currentUserId && <button className="filter-button" type="button" onClick={() => { setSelected(user); setNotice(null) }}>
              {t(user.status === 'ACTIVE' ? 'adminUserSuspend' : 'adminUserRestore')}
            </button>}
        </li>)}</ul>
        {data.items.length === 0 && <p className="news-state">{t('adminUsersEmpty')}</p>}
        {(query.page > 0 || data.totalPages > 1) && <Pagination page={query.page} totalPages={data.totalPages}
          label={t('adminUsersPages')} onPageChange={nextPage => { setSelected(null); setQuery({ ...query, page: nextPage }) }}
          pageLabel={current => t('adminPage', { page: formatNumber(current + 1) })} />}
      </>}
  </main>
}
