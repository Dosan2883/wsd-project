import type { FormEvent } from 'react'

export default function AuthPanel({ signup, email, password, pending, notice, needsLogin, error, fields,
  onEmailChange, onPasswordChange, onSubmit, onNavigate }: {
  signup: boolean; email: string; password: string; pending: boolean; notice: string; needsLogin: boolean
  error: string; fields: Record<string, string>; onEmailChange: (value: string) => void
  onPasswordChange: (value: string) => void; onSubmit: (event: FormEvent) => void
  onNavigate: (page: 'login' | 'signup') => void
}) {
  return <section className="panel" aria-labelledby="panel-title">
    <div className="step-label">ACCOUNT / {signup ? 'JOIN' : 'SIGN IN'}</div>
    <h2 id="panel-title">{signup ? '계정을 만들어 보세요' : '다시 만나 반가워요'}</h2>
    <p className="subtitle">{signup ? '이메일로 간단하게 시작하세요.' : '로그인하고 GAMELOG를 시작하세요.'}</p>
    {notice && <p className="notice" role="status">{notice}</p>}
    {needsLogin && <p className="notice">로그인이 필요합니다.</p>}
    {error && <p className="error" role="alert">{error}</p>}
    <form onSubmit={onSubmit}>
      <div className="field"><label htmlFor="email">이메일</label><input id="email" type="email" autoComplete="email"
        placeholder="you@example.com" value={email} maxLength={254} required disabled={pending}
        onChange={event => onEmailChange(event.target.value)} aria-invalid={!!fields.email}
        aria-describedby={fields.email ? 'email-error' : undefined} />
        {fields.email && <span className="field-error" id="email-error">{fields.email}</span>}</div>
      <div className="field"><label htmlFor="password">비밀번호</label><input id="password" type="password"
        autoComplete={signup ? 'new-password' : 'current-password'} placeholder="8자 이상 입력해 주세요"
        value={password} minLength={8} maxLength={72} required disabled={pending}
        onChange={event => onPasswordChange(event.target.value)} aria-invalid={!!fields.password}
        aria-describedby="password-help password-error" />
        <span className="field-help" id="password-help">8자 이상 · UTF-8 기준 최대 72바이트</span>
        {fields.password && <span className="field-error" id="password-error">{fields.password}</span>}</div>
      <button className="primary-button" disabled={pending} type="submit">
        {pending ? '처리 중…' : signup ? '회원가입' : '로그인'}<span aria-hidden="true">↗</span>
      </button>
    </form>
    <p className="switch-form">{signup ? '이미 계정이 있으신가요?' : '아직 계정이 없으신가요?'}{' '}
      <button className="text-button" onClick={() => onNavigate(signup ? 'login' : 'signup')}>{signup ? '로그인' : '회원가입'}</button>
    </p>
    <div className="session-note"><span aria-hidden="true">◈</span><p>로그인은 현재 탭에서 유지되며, 새로고침 시 서버에서 다시 확인합니다.<br />인증이 만료되면 다시 로그인해 주세요.</p></div>
  </section>
}
