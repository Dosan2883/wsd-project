import type { Session } from './api'

export default function AccountPanel({ session, pending, notice, adminMessage, onRefresh, onCheckAdmin }: {
  session: Session; pending: boolean; notice: string; adminMessage: string
  onRefresh: () => void; onCheckAdmin: () => void
}) {
  return <section className="panel" aria-labelledby="panel-title">
    <div className="step-label">ACCOUNT / PROFILE</div>
    <h2 id="panel-title">내 계정</h2>
    <p className="subtitle">현재 계정의 인증 정보를 확인할 수 있어요.</p>
    {notice && <p className="notice" role="status">{notice}</p>}
    <dl className="profile">
      <div><dt>이메일</dt><dd>{session.user.email}</dd></div>
      <div><dt>권한</dt><dd><span className="badge">{session.user.role === 'ADMIN' ? '관리자' : '일반 회원'}</span></dd></div>
      <div><dt>계정 상태</dt><dd>{session.user.status === 'ACTIVE' ? '활성' : '정지'}</dd></div>
      <div><dt>가입일</dt><dd>{new Date(session.user.createdAt).toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul' })}</dd></div>
    </dl>
    <button className="primary-button" disabled={pending} onClick={onRefresh}>
      {pending ? '확인 중…' : '내 정보 새로 확인'}<span aria-hidden="true">↻</span>
    </button>
    {session.user.role === 'ADMIN' && <>
      <p className="field-help">서버에서 현재 관리자 권한을 검사합니다.</p>
      <button className="primary-button" disabled={pending} onClick={onCheckAdmin}>
        {pending ? '확인 중…' : '관리자 권한 확인'}<span aria-hidden="true">↗</span>
      </button>
      {adminMessage && <p className="notice" role="status">{adminMessage}</p>}
    </>}
    <div className="session-note"><span aria-hidden="true">◈</span><p>로그인은 현재 탭에서 유지되며, 새로고침 시 서버에서 다시 확인합니다.<br />인증이 만료되면 다시 로그인해 주세요.</p></div>
  </section>
}
