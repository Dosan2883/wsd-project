import type { Session } from './api'

export default function HeaderNav({ session, page, restoring, onLogout }: {
  session: Session | null; page: string; restoring: boolean; onLogout: () => void
}) {
  const adminReports = page === 'reports' || page === 'moderation-actions'
  return <header className="header">
    <a href="#/articles" className="brand" aria-label="GAMELOG 홈"><span className="brand-icon">G</span> GAMELOG<span className="brand-dot">.</span></a>
    <span className="header-caption">게임의 다음 소식을 만나는 곳</span>
    {session && <nav className="header-nav" aria-label="회원 메뉴">
      <a className="text-button" href="#/articles" aria-current={page === 'articles' ? 'page' : undefined}>글 목록</a>
      <a className="text-button" href="#/games" aria-current={page === 'games' || page === 'game-detail' ? 'page' : undefined}>게임</a>
      <a className="text-button" href="#/my-page" aria-current={page === 'my-page' ? 'page' : undefined}>마이페이지</a>
      <a className="text-button" href="#/my-reports" aria-current={page === 'my-reports' ? 'page' : undefined}>내 신고</a>
      {session.user.role === 'ADMIN' && <>
        <a className="text-button" href="#/reports" aria-current={adminReports ? 'page' : undefined}>신고 관리</a>
        <a className="text-button" href="#/users" aria-current={page === 'users' ? 'page' : undefined}>회원 관리</a>
        <a className="text-button" href="#/ingestions" aria-current={page === 'ingestions' ? 'page' : undefined}>수집 관리</a>
      </>}
      <a className="text-button" href="#/account" aria-current={page === 'account' ? 'page' : undefined}>내 계정</a>
      <button className="text-button" onClick={onLogout}>로그아웃</button>
    </nav>}
    {!session && !restoring && <nav className="header-nav" aria-label="계정 메뉴">
      <a className="text-button" href="#/games" aria-current={page === 'games' || page === 'game-detail' ? 'page' : undefined}>게임</a>
      <a className="text-button" href="#/login" aria-current={page === 'login' ? 'page' : undefined}>로그인</a>
      <a className="text-button" href="#/signup" aria-current={page === 'signup' ? 'page' : undefined}>회원가입</a>
    </nav>}
  </header>
}
