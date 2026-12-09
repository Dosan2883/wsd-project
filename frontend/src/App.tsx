import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, isAuthFailure, toApiError } from './api'
import type { Session, Suspension, User } from './api'
import ArticleBrowser from './ArticleBrowser'
import { forgetSession, readSession, rememberSession } from './session'
import { koreanDate } from './articles'
import IngestionPanel from './IngestionPanel'
import ModerationHistory from './ModerationHistory'
import MyReports from './MyReports'
import ReportInbox from './ReportInbox'
import UserManagement from './UserManagement'
import BookmarkList from './BookmarkList'
import GameDetailPage from './GameDetailPage'
import GameCatalogPage from './GameCatalogPage'
import { useHashChange } from './useHashChange'
import HeaderNav from './HeaderNav'
import AuthPanel from './AuthPanel'
import AccountPanel from './AccountPanel'

type Page = 'login' | 'signup' | 'account' | 'articles' | 'games' | 'game-detail' | 'ingestions' | 'my-reports' | 'reports' | 'moderation-actions' | 'users' | 'my-page'
function initialPage(): Page {
  const path = window.location.hash.slice(2).split('?')[0]
  if (!path || path === 'articles' || path.startsWith('articles/')) return 'articles'
  if (path === 'admin') return 'account'
  if (path === 'games') return 'games'
  if (path.startsWith('games/')) return 'game-detail'
  return ['login', 'signup', 'account', 'ingestions', 'my-reports', 'reports', 'moderation-actions', 'users', 'my-page'].includes(path) ? path as Page : 'articles'
}

export default function App() {
  const [page, setPage] = useState<Page>(initialPage)
  const [session, setSession] = useState<Session | null>(null)
  const [storedSession] = useState(readSession)
  const [restoring, setRestoring] = useState(Boolean(storedSession))
  const [suspension, setSuspension] = useState<Suspension | null>(null)
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [fields, setFields] = useState<Record<string, string>>({})
  const [pending, setPending] = useState(false)
  const [adminMessage, setAdminMessage] = useState('')
  const requestRef = useRef<AbortController | null>(null)

  const navigate = useCallback((next: Exclude<Page, 'game-detail'>) => {
    requestRef.current?.abort()
    setPending(false)
    setPage(next)
    window.location.hash = `/${next}`
    setPassword('')
    setError('')
    setFields({})
    setAdminMessage('')
  }, [])

  const clearSession = useCallback((message: string, keepArticleRoute = false) => {
    forgetSession()
    setSession(null)
    setSuspension(null)
    if (!keepArticleRoute || !['articles', 'games', 'game-detail'].includes(initialPage())) navigate('login')
    setNotice(message)
  }, [navigate])

  const handleAuthFailure = useCallback((failure: ApiError) => {
    clearSession(failure.message, true)
    if (failure.code === 'ACCOUNT_SUSPENDED') {
      setSuspension(failure.suspension ?? { reason: '자세한 정지 사유는 관리자에게 문의해 주세요.', suspendedAt: null })
    }
  }, [clearSession])

  useEffect(() => {
    if (!storedSession) return
    const controller = new AbortController()
    async function restoreSession() {
      try {
        const user = await api<User>('/me', { token: storedSession!.accessToken, signal: controller.signal })
        if (controller.signal.aborted) return
        if (Date.parse(storedSession!.expiresAt) <= Date.now()) {
          clearSession('로그인이 만료되었습니다. 다시 로그인해 주세요.', true)
          return
        }
        setSession({ ...storedSession!, tokenType: 'Bearer', user })
        const currentPage = initialPage()
        if (currentPage === 'login' || currentPage === 'signup') navigate('articles')
      } catch (caught) {
        if (!controller.signal.aborted) handleAuthFailure(toApiError(caught, '로그인 정보를 확인하지 못했습니다.'))
      } finally { if (!controller.signal.aborted) setRestoring(false) }
    }
    void restoreSession()
    return () => controller.abort()
  }, [storedSession, clearSession, handleAuthFailure, navigate])

  useHashChange(() => {
    const next = initialPage()
    requestRef.current?.abort()
    setPending(false)
    setPassword('')
    setError('')
    setFields({})
    setPage(next)
  })
  useEffect(() => () => requestRef.current?.abort(), [])

  useEffect(() => {
    if (!session) return
    const timeout = window.setTimeout(() => clearSession('로그인이 만료되었습니다. 다시 로그인해 주세요.', true), Math.max(0, Date.parse(session.expiresAt) - Date.now()))
    return () => window.clearTimeout(timeout)
  }, [session, clearSession])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (pending) return
    setError(''); setNotice(''); setFields({})
    if (new TextEncoder().encode(password).length > 72) { setFields({ password: '비밀번호는 UTF-8 기준 72바이트 이하로 입력해 주세요.' }); return }
    setPending(true)
    const controller = new AbortController()
    requestRef.current = controller
    try {
      if (page === 'signup') {
        await api<User>('/auth/signup', { method: 'POST', body: { email, password }, signal: controller.signal })
        if (controller.signal.aborted) return
        navigate('login')
        setNotice('회원가입이 완료되었습니다. 새 계정으로 로그인해 주세요.')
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
      const failure = toApiError(caught, '요청을 처리하지 못했습니다.')
      if (failure.code === 'ACCOUNT_SUSPENDED') { handleAuthFailure(failure); return }
      setError(failure.message)
      setFields(failure.fields ?? {})
    } finally { if (!controller.signal.aborted) setPending(false) }
  }

  async function checkAccess(admin: boolean) {
    if (!session || pending) return
    setPending(true); setError(''); setNotice(''); setAdminMessage('')
    const controller = new AbortController()
    requestRef.current = controller
    try {
      if (admin) {
        const result = await api<{ message: string }>('/admin/access', { token: session.accessToken, signal: controller.signal })
        if (!controller.signal.aborted) setAdminMessage(result.message)
      } else {
        const user = await api<User>('/me', { token: session.accessToken, signal: controller.signal })
        if (!controller.signal.aborted) { setSession({ ...session, user }); setNotice('서버에서 현재 회원 정보를 확인했습니다.') }
      }
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = toApiError(caught, '계정 정보를 확인하지 못했습니다.')
      if (isAuthFailure(failure)) handleAuthFailure(failure)
      else setError(failure.message)
    } finally { if (!controller.signal.aborted) setPending(false) }
  }

  const adminReports = page === 'reports' || page === 'moderation-actions'
  const adminManagement = adminReports || page === 'users'
  const needsLogin = (page === 'account' || page === 'ingestions' || page === 'my-reports' || page === 'my-page' || adminManagement) && !session
  const form = page === 'login' || page === 'signup' || needsLogin
  const signup = page === 'signup'
  let reportsView = null
  if (session) {
    const access = { token: session.accessToken, onAuthFailure: handleAuthFailure }
    if (page === 'my-reports') reportsView = <MyReports {...access} />
    if (page === 'my-page') reportsView = <BookmarkList {...access} />
    if (adminManagement) {
      if (session.user.role !== 'ADMIN') {
        reportsView = <main className="news-layout"><p className="news-state" role="alert">{page === 'users' ? '회원 관리는 관리자만 이용할 수 있습니다.' : '신고 관리는 관리자만 이용할 수 있습니다.'}</p></main>
      } else {
        reportsView = page === 'users' ? <UserManagement {...access} currentUserId={session.user.id} />
          : page === 'reports' ? <ReportInbox {...access} /> : <ModerationHistory {...access} />
      }
    }
  }
  return <div className="shell">
    <HeaderNav session={session} page={page} restoring={restoring} onLogout={() => clearSession('로그아웃되었습니다.')} />
    {suspension && <section className="suspension-banner" role="alert" aria-label="계정 정지 안내"><h2>계정 이용이 정지되었습니다</h2><dl><div><dt>정지 사유</dt><dd>{suspension.reason}</dd></div><div><dt>정지 일시</dt><dd>{suspension.suspendedAt && Number.isFinite(Date.parse(suspension.suspendedAt)) ? `${koreanDate(suspension.suspendedAt)} (한국 시간)` : '과거 정지 일시가 등록되어 있지 않습니다.'}</dd></div></dl></section>}
    {!restoring && (page === 'articles' || page === 'games' || page === 'game-detail') && notice && <p className="notice" role="status">{notice}</p>}
    {restoring ? <main className="news-layout"><p className="news-state" role="status">서버에서 로그인 정보를 확인하는 중입니다…</p></main> : reportsView ?? (page === 'ingestions' && session ? <IngestionPanel token={session.accessToken} onAuthFailure={handleAuthFailure} /> : page === 'game-detail' ? <GameDetailPage token={session?.accessToken} onAuthFailure={handleAuthFailure} /> : page === 'games' ? <GameCatalogPage token={session?.accessToken} onAuthFailure={handleAuthFailure} /> : page === 'articles' ? <ArticleBrowser token={session?.accessToken} onSessionExpired={handleAuthFailure} /> : <main className="layout">
      <aside className="intro">
        <span className="eyebrow">YOUR NEXT CHAPTER</span>
        <h1>좋아하는 게임의<br />다음 이야기를<br /><span>함께 만나세요.</span></h1>
        <p>게임 소식을 읽고, 생각을 나누고.<br />나만의 게임 기록을 시작하는 첫걸음.</p>
        <div className="orbit" aria-hidden="true"><div className="orbit-ring" /><span className="orbit-center">G</span><span className="orbit-tag one">NEWS</span><span className="orbit-tag two">COMMUNITY</span><span className="orbit-star">✦</span></div>
        <div className="intro-footer"><span className="status-dot" /> GAME NEWS & COMMUNITY</div>
      </aside>
      {form ? <AuthPanel signup={signup} email={email} password={password} pending={pending} notice={notice}
        needsLogin={needsLogin} error={error} fields={fields} onEmailChange={setEmail} onPasswordChange={setPassword}
        onSubmit={submit} onNavigate={next => { navigate(next); setNotice('') }} />
        : session && <AccountPanel session={session} pending={pending} notice={notice} adminMessage={adminMessage}
          onRefresh={() => { void checkAccess(false) }} onCheckAdmin={() => { void checkAccess(true) }} />}
    </main>)}
    <footer className="footer"><span>© {new Date().getFullYear()} GAMELOG</span><span>게임을 좋아하는 우리를 위한 공간</span></footer>
  </div>
}

