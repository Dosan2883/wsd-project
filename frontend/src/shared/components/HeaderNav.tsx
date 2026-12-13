import type { Session } from '../api'
import { useLocale } from '../i18n/LocaleContext'
import type { IconName } from './Icon'
import { IconLink } from './IconAction'

export default function HeaderNav({ session, page, restoring, onLogout }: {
  session: Session | null; page: string; restoring: boolean; onLogout: () => void
}) {
  const { t } = useLocale()
  const adminReports = page === 'reports' || page === 'moderation-actions'
  const item = (href: string, icon: IconName, label: string, current: boolean) =>
    <IconLink href={href} icon={icon} label={label} aria-current={current ? 'page' : undefined} />
  const games = page === 'games' || page === 'game-detail'
  return <header className="header">
    <a href="#/articles" className="brand" aria-label={t('homeLink')}><span className="brand-icon">G</span> GAMELOG<span className="brand-dot">.</span></a>
    <span className="header-caption">{t('headerCaption')}</span>
    {session && <nav className="header-nav" aria-label={t('memberMenu')}>
      {item('#/articles', 'news', t('navNews'), page === 'articles')}
      {item('#/games', 'gamepad', t('navGames'), games)}
      {item('#/my-page', 'user', t('navMyPage'), page === 'my-page')}
      {item('#/my-reports', 'flag', t('navMyReports'), page === 'my-reports')}
      {session.user.role === 'ADMIN' && <>
        <span className="header-nav-divider" aria-hidden="true" />
        {item('#/reports', 'shield', t('navReports'), adminReports)}
        {item('#/users', 'users', t('navUsers'), page === 'users')}
        {item('#/ingestions', 'database', t('navIngestion'), page === 'ingestions')}
      </>}
      <span className="header-nav-divider" aria-hidden="true" />
      {item('#/account', 'settings', t('navAccount'), page === 'account')}
      <button type="button" className="text-button" onClick={onLogout}>{t('navLogout')}</button>
    </nav>}
    {!session && !restoring && <nav className="header-nav" aria-label={t('accountMenu')}>
      {item('#/articles', 'news', t('navNews'), page === 'articles')}
      {item('#/games', 'gamepad', t('navGames'), games)}
      <span className="header-nav-divider" aria-hidden="true" />
      <a className="text-button" href="#/login" aria-current={page === 'login' ? 'page' : undefined}>{t('navLogin')}</a>
      <a className="text-button" href="#/signup" aria-current={page === 'signup' ? 'page' : undefined}>{t('navSignup')}</a>
    </nav>}
  </header>
}
