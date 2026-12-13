import type { Session } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import Icon from '../../shared/components/Icon'
import { IconButton } from '../../shared/components/IconAction'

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
    <div className="account-actions">
      <IconButton className="primary-button" icon="refresh" busy={pending} disabled={pending}
        label={t(pending ? 'accountChecking' : 'accountRefresh')} showLabel trailing onClick={onRefresh} />
      {session.user.role === 'ADMIN' && <>
        <p className="field-help">{t('accountAdminHelp')}</p>
        <IconButton className="primary-button" icon="shield" busy={pending} disabled={pending}
          label={t(pending ? 'accountChecking' : 'accountAdminCheck')} showLabel trailing onClick={onCheckAdmin} />
        {adminMessage && <p className="notice" role="status">{adminMessage}</p>}
      </>}
    </div>
    <div className="session-note"><Icon name="info" size={16} /><p>{t('accountSessionNote')}<br />{t('accountSessionExpiry')}</p></div>
  </section>
}
