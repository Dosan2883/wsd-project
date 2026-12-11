import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './shared/api'
import type { Session, Suspension, User } from './shared/api'
import ArticleBrowser from './features/articles/ArticleBrowser'
import { forgetSession, readSession, rememberSession } from './shared/session'
import IngestionPanel from './features/admin/IngestionPanel'
import ModerationHistory from './features/reports/ModerationHistory'
import MyReports from './features/reports/MyReports'
import ReportInbox from './features/reports/ReportInbox'
import UserManagement from './features/admin/UserManagement'
import BookmarkList from './features/games/BookmarkList'
import GameDetailPage from './features/games/GameDetailPage'
import GameCatalogPage from './features/games/GameCatalogPage'
import { useHashChange } from './shared/hooks/useHashChange'
import HeaderNav from './shared/components/HeaderNav'
import AuthPanel from './features/auth/AuthPanel'
import AccountPanel from './features/auth/AccountPanel'
import { useLocale } from './shared/i18n/LocaleContext'
import type { MessageKey } from './shared/i18n/types'
import { hashUrl } from './shared/routing'
import { useAbortableAction } from './shared/hooks/useAbortableAction'

type Page = 'login' | 'signup' | 'account' | 'articles' | 'games' | 'game-detail' | 'ingestions' | 'my-reports' | 'reports' | 'moderation-actions' | 'users' | 'my-page'
type Notice = MessageKey | { failure: ApiError; fallback: MessageKey }
const MAX_TIMER_DELAY_MS = 2147483647
function initialPage(): Page {
  const path = hashUrl(window.location.hash).pathname.slice(1)
  if (!path || path === 'articles' || path.startsWith('articles/')) return 'articles'
  if (path === 'admin') return 'account'
  if (path === 'games') return 'games'
  if (path.startsWith('games/')) return 'game-detail'
  return ['login', 'signup', 'account', 'ingestions', 'my-reports', 'reports', 'moderation-actions', 'users', 'my-page'].includes(path) ? path as Page : 'articles'
}

export default function App() {
  const { t, formatDateTime, showError, showFields } = useLocale()
  const [page, setPage] = useState<Page>(initialPage)
  const [session, setSession] = useState<Session | null>(null)
  const [storedSession] = useState(readSession)
  const [restoring, setRestoring] = useState(Boolean(storedSession))
  const [suspension, setSuspension] = useState<Suspension | true | null>(null)
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)
  const [error, setError] = useState<{ failure: ApiError; fallback: MessageKey } | null>(null)
  const [passwordTooLong, setPasswordTooLong] = useState(false)
  const [pending, setPending] = useState(false)
  const [adminVerified, setAdminVerified] = useState(false)
  const request = useAbortableAction()
  const preserveNextHashNotice = useRef(false)

  const navigate = useCallback((next: Exclude<Page, 'game-detail'>) => {
    request.cancel()
    setPending(false)
    setPage(next)
    const nextHash = `#/${next}`
    preserveNextHashNotice.current = window.location.hash !== nextHash
    window.location.hash = `/${next}`
    setPassword('')
    setError(null)
    setNotice(null)
    setPasswordTooLong(false)
    setAdminVerified(false)
  }, [request.cancel])

  const clearSession = useCallback((message: Notice, keepArticleRoute = false) => {
    forgetSession()
    setSession(null)
    setSuspension(null)
    if (!keepArticleRoute || !['articles', 'games', 'game-detail'].includes(initialPage())) navigate('login')
    setNotice(message)
  }, [navigate])

  const handleAuthFailure = useCallback((failure: ApiError, fallback: MessageKey = 'sessionRestoreFailed') => {
    clearSession({ failure, fallback }, true)
    if (failure.code === 'ACCOUNT_SUSPENDED') {
      setSuspension(failure.suspension ?? true)
    }
  }, [clearSession])

  useEffect(() => {
    if (!storedSession) return
    const controller = new AbortController()
    async function restoreSession() {
      try {
        const user = await api<User>('/me', { token: storedSession!.accessToken, signal: controller.signal })
        if (controller.signal.aborted) return
        const expiresAt = Date.parse(storedSession!.expiresAt)
        if (!Number.isFinite(expiresAt) || expiresAt <= Date.now()) {
          clearSession('sessionExpired', true)
          return
        }
        setSession({ ...storedSession!, tokenType: 'Bearer', user })
        const currentPage = initialPage()
        if (currentPage === 'login' || currentPage === 'signup') navigate('articles')
      } catch (caught) {
        if (!controller.signal.aborted) handleAuthFailure(toApiError(caught, ''))
      } finally { if (!controller.signal.aborted) setRestoring(false) }
    }
    void restoreSession()
    return () => controller.abort()
  }, [storedSession, clearSession, handleAuthFailure, navigate])

  useHashChange(() => {
    const next = initialPage()
    const preserveNotice = preserveNextHashNotice.current
    preserveNextHashNotice.current = false
    request.cancel()
    setPending(false)
    setPassword('')
    setError(null)
    if (!preserveNotice) setNotice(null)
    setPasswordTooLong(false)
    setAdminVerified(false)
    setPage(next)
  })

  useEffect(() => {
    if (!session) return
    let timeout = 0
    const checkExpiry = () => {
      const expiresAt = Date.parse(session.expiresAt)
      if (!Number.isFinite(expiresAt)) { clearSession('sessionRestoreFailed', true); return }
      const remaining = expiresAt - Date.now()
      if (remaining <= 0) { clearSession('sessionExpired', true); return }
      timeout = window.setTimeout(checkExpiry, Math.min(remaining, MAX_TIMER_DELAY_MS))
    }
    checkExpiry()
    return () => window.clearTimeout(timeout)
  }, [session, clearSession])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (pending) return
    setError(null); setNotice(null); setPasswordTooLong(false)
    if (new TextEncoder().encode(password).length > 72) { setPasswordTooLong(true); return }
    const controller = request.start()
    if (!controller) return
    setPending(true)
    try {
      if (page === 'signup') {
        await api<User>('/auth/signup', { method: 'POST', body: { email, password }, signal: controller.signal })
        if (controller.signal.aborted) return
        navigate('login')
        setNotice('signupComplete')
      } else {
        const result = await api<Session>('/auth/login', { method: 'POST', body: { email, password }, signal: controller.signal })
        if (controller.signal.aborted) return
        setSession(result)
        rememberSession(result)
        setSuspension(null)
        navigate('articles')
      }
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (failure.code === 'ACCOUNT_SUSPENDED') { handleAuthFailure(failure); return }
      setError({ failure, fallback: 'requestFailed' })
    } finally {
      request.finish(controller)
      if (!controller.signal.aborted) setPending(false)
    }
  }

  async function checkAccess(admin: boolean) {
    if (!session || pending) return
    const controller = request.start()
    if (!controller) return
    setPending(true); setError(null); setNotice(null); setAdminVerified(false)
    try {
      if (admin) {
        await api<{ message: string }>('/admin/access', { token: session.accessToken, signal: controller.signal })
        if (!controller.signal.aborted) setAdminVerified(true)
      } else {
        const user = await api<User>('/me', { token: session.accessToken, signal: controller.signal })
        if (!controller.signal.aborted) { setSession({ ...session, user }); setNotice('accountChecked') }
      }
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '')
      if (isAuthFailure(failure)) handleAuthFailure(failure)
      else setError({ failure, fallback: 'accountCheckFailed' })
    } finally {
      request.finish(controller)
      if (!controller.signal.aborted) setPending(false)
    }
  }

  const adminReports = page === 'reports' || page === 'moderation-actions'
  const adminManagement = adminReports || page === 'users' || page === 'ingestions'
  const needsLogin = (page === 'account' || page === 'my-reports' || page === 'my-page' || adminManagement) && !session
  const form = page === 'login' || page === 'signup' || needsLogin
  const signup = page === 'signup'
  let reportsView = null
  if (session) {
    const access = { token: session.accessToken, onAuthFailure: handleAuthFailure }
    if (page === 'my-reports') reportsView = <MyReports {...access} />
    if (page === 'my-page') reportsView = <BookmarkList {...access} />
    if (adminManagement) {
      if (session.user.role !== 'ADMIN') {
        const message = page === 'ingestions' ? 'ingestionAdminOnly' : page === 'users' ? 'usersAdminOnly' : 'reportsAdminOnly'
        reportsView = <main className="news-layout"><p className="news-state" role="alert">{t(message)}</p></main>
      } else {
        reportsView = page === 'ingestions' ? <IngestionPanel token={session.accessToken} onAuthFailure={handleAuthFailure} />
          : page === 'users' ? <UserManagement {...access} currentUserId={session.user.id} />
            : page === 'reports' ? <ReportInbox {...access} /> : <ModerationHistory {...access} />
      }
    }
  }
  const noticeText = typeof notice === 'string' ? t(notice) : notice ? showError(notice.failure, notice.fallback) : ''
  const errorText = error ? showError(error.failure, error.fallback) : ''
  const suspensionDate = formatDateTime(suspension && suspension !== true ? suspension.suspendedAt : null, true)
  const fields = passwordTooLong ? { password: t('passwordSize') } : showFields(error?.failure.fields ?? {})
  return <div className="shell">
    <HeaderNav session={session} page={page} restoring={restoring} onLogout={() => clearSession('loggedOut')} />
    {suspension && <section className="suspension-banner" role="alert" aria-label={t('suspensionBanner')}>
      <h2>{t('suspensionTitle')}</h2><dl><div><dt>{t('suspensionReason')}</dt><dd>{suspension === true ? t('suspensionUnknownReason') : suspension.reason}</dd></div>
        <div><dt>{t('suspensionDate')}</dt><dd>{suspensionDate || t('suspensionUnknownDate')}</dd></div></dl>
    </section>}
    {!restoring && (page === 'articles' || page === 'games' || page === 'game-detail') && noticeText && <p className="notice" role="status">{noticeText}</p>}
    {restoring ? <main className="news-layout"><p className="news-state" role="status">{t('sessionRestoring')}</p></main> : reportsView ?? (page === 'game-detail' ? <GameDetailPage token={session?.accessToken} onAuthFailure={handleAuthFailure} /> : page === 'games' ? <GameCatalogPage token={session?.accessToken} onAuthFailure={handleAuthFailure} /> : page === 'articles' ? <ArticleBrowser token={session?.accessToken} onSessionExpired={handleAuthFailure} /> : <main className="layout">
      <aside className="intro">
        <span className="eyebrow">{t('introEyebrow')}</span>
        <h1>{t('introTitleFirst')}{' '}<br />{t('introTitleSecond')}{' '}<br /><span>{t('introTitleLast')}</span></h1>
        <p>{t('introFirst')}{' '}<br />{t('introSecond')}</p>
        <div className="orbit" aria-hidden="true"><div className="orbit-ring" /><span className="orbit-center">G</span><span className="orbit-tag one">{t('introNews')}</span><span className="orbit-tag two">{t('introCommunity')}</span><span className="orbit-star">✦</span></div>
        <div className="intro-footer"><span className="status-dot" /> {t('introFooter')}</div>
      </aside>
      {form ? <AuthPanel signup={signup} email={email} password={password} pending={pending} notice={noticeText}
        needsLogin={needsLogin} error={errorText} fields={fields} onEmailChange={setEmail} onPasswordChange={setPassword}
        onSubmit={submit} onNavigate={next => { navigate(next); setNotice(null) }} />
        : session && <AccountPanel session={session} pending={pending} notice={noticeText} error={errorText} adminMessage={adminVerified ? t('adminChecked') : ''}
          onRefresh={() => { void checkAccess(false) }} onCheckAdmin={() => { void checkAccess(true) }} />}
    </main>)}
    <footer className="footer"><span>© {new Date().getFullYear()} GAMELOG</span><span>{t('footerTagline')}</span></footer>
  </div>
}

