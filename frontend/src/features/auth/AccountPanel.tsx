import type { Session } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'

export default function AccountPanel({ session, pending, notice, adminMessage, error, onRefresh, onCheckAdmin }: {
  session: Session; pending: boolean; notice: string; adminMessage: string; error?: string
  onRefresh: () => void; onCheckAdmin: () => void
}) {
  const { t, formatDate } = useLocale()
  return <section className="panel" aria-labelledby="panel-title">
    <div className="step-label">{t('accountProfileLabel')}</div>
    <h2 id="panel-title">{t('accountTitle')}</h2>
    <p className="subtitle">{t('accountSubtitle')}</p>
    {notice && <p className="notice" role="status">{notice}</p>}
    {error && <p className="error" role="alert">{error}</p>}
    <dl className="profile">
      <div><dt>{t('accountEmail')}</dt><dd>{session.user.email}</dd></div>
      <div><dt>{t('accountRole')}</dt><dd><span className="badge">{t(session.user.role === 'ADMIN' ? 'accountAdmin' : 'accountMember')}</span></dd></div>
      <div><dt>{t('accountStatus')}</dt><dd>{t(session.user.status === 'ACTIVE' ? 'accountActive' : 'accountSuspended')}</dd></div>
      <div><dt>{t('accountJoined')}</dt><dd><time dateTime={session.user.createdAt}>{formatDate(session.user.createdAt)}</time></dd></div>
    </dl>
    <button type="button" className="primary-button" disabled={pending} onClick={onRefresh}>
      {t(pending ? 'accountChecking' : 'accountRefresh')}<span aria-hidden="true">↻</span>
    </button>
    {session.user.role === 'ADMIN' && <>
      <p className="field-help">{t('accountAdminHelp')}</p>
      <button type="button" className="primary-button" disabled={pending} onClick={onCheckAdmin}>
        {t(pending ? 'accountChecking' : 'accountAdminCheck')}<span aria-hidden="true">↗</span>
      </button>
      {adminMessage && <p className="notice" role="status">{adminMessage}</p>}
    </>}
    <div className="session-note"><span aria-hidden="true">◈</span><p>{t('accountSessionNote')}<br />{t('accountSessionExpiry')}</p></div>
  </section>
}
