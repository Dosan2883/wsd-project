import type { FormEvent } from 'react'
import { useLocale } from '../../shared/i18n/LocaleContext'
import Icon from '../../shared/components/Icon'

export default function AuthPanel({ signup, email, password, pending, notice, needsLogin, error, fields,
  onEmailChange, onPasswordChange, onSubmit, onNavigate }: {
  signup: boolean; email: string; password: string; pending: boolean; notice: string; needsLogin: boolean
  error: string; fields: Record<string, string>; onEmailChange: (value: string) => void
  onPasswordChange: (value: string) => void; onSubmit: (event: FormEvent) => void
  onNavigate: (page: 'login' | 'signup') => void
}) {
  const { t } = useLocale()
  return <section className="panel" aria-labelledby="panel-title">
    <div className="step-label">{t(signup ? 'authSignupLabel' : 'authLoginLabel')}</div>
    <h2 id="panel-title">{t(signup ? 'authSignupTitle' : 'authLoginTitle')}</h2>
    <p className="subtitle">{t(signup ? 'authSignupSubtitle' : 'authLoginSubtitle')}</p>
    {notice && <p className="notice" role="status">{notice}</p>}
    {needsLogin && <p className="notice">{t('authNeedsLogin')}</p>}
    {error && <p className="error" role="alert">{error}</p>}
    <form onSubmit={onSubmit}>
      <div className="field"><label htmlFor="email">{t('accountEmail')}</label><input id="email" type="email" autoComplete="email"
        placeholder="you@example.com" value={email} maxLength={254} required disabled={pending}
        onChange={event => onEmailChange(event.target.value)} aria-invalid={!!fields.email}
        aria-describedby={fields.email ? 'email-error' : undefined} />
        {fields.email && <span className="field-error" id="email-error">{fields.email}</span>}</div>
      <div className="field"><label htmlFor="password">{t('authPassword')}</label><input id="password" type="password"
        autoComplete={signup ? 'new-password' : 'current-password'} placeholder={t('authPasswordPlaceholder')}
        value={password} minLength={8} maxLength={72} required disabled={pending}
        onChange={event => onPasswordChange(event.target.value)} aria-invalid={!!fields.password}
        aria-describedby={fields.password ? 'password-help password-error' : 'password-help'} />
        <span className="field-help" id="password-help">{t('authPasswordHelp')}</span>
        {fields.password && <span className="field-error" id="password-error">{fields.password}</span>}</div>
      <button className="primary-button auth-submit" disabled={pending} type="submit">
        {t(pending ? 'authSubmitting' : signup ? 'authSignup' : 'authLogin')}
      </button>
    </form>
    <p className="switch-form">{t(signup ? 'authHaveAccount' : 'authNeedAccount')}{' '}
      <button type="button" className="text-button" onClick={() => onNavigate(signup ? 'login' : 'signup')}>{t(signup ? 'authLogin' : 'authSignup')}</button>
    </p>
    <div className="session-note"><Icon name="info" size={16} /><p>{t('accountSessionNote')}<br />{t('accountSessionExpiry')}</p></div>
  </section>
}
