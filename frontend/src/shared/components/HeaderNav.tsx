import type { Session } from '../api'
import { useLocale } from '../i18n/LocaleContext'
import { countryLabel, useRegion } from '../contexts/RegionContext'

export default function HeaderNav({ session, page, restoring, onLogout }: {
  session: Session | null; page: string; restoring: boolean; onLogout: () => void
}) {
  const { locale, setLocale, t } = useLocale()
  const { enabled, country, countries, selectCountry, loadFailed, retry } = useRegion()
  const adminReports = page === 'reports' || page === 'moderation-actions'
  return <header className="header">
    <a href="#/articles" className="brand" aria-label={t('homeLink')}><span className="brand-icon">G</span> GAMELOG<span className="brand-dot">.</span></a>
    <span className="header-caption">{t('headerCaption')}</span>
    {session && <nav className="header-nav" aria-label={t('memberMenu')}>
      <a className="text-button" href="#/articles" aria-current={page === 'articles' ? 'page' : undefined}>{t('navNews')}</a>
      <a className="text-button" href="#/games" aria-current={page === 'games' || page === 'game-detail' ? 'page' : undefined}>{t('navGames')}</a>
      <a className="text-button" href="#/my-page" aria-current={page === 'my-page' ? 'page' : undefined}>{t('navMyPage')}</a>
      <a className="text-button" href="#/my-reports" aria-current={page === 'my-reports' ? 'page' : undefined}>{t('navMyReports')}</a>
      {session.user.role === 'ADMIN' && <>
        <a className="text-button" href="#/reports" aria-current={adminReports ? 'page' : undefined}>{t('navReports')}</a>
        <a className="text-button" href="#/users" aria-current={page === 'users' ? 'page' : undefined}>{t('navUsers')}</a>
        <a className="text-button" href="#/ingestions" aria-current={page === 'ingestions' ? 'page' : undefined}>{t('navIngestion')}</a>
      </>}
      <a className="text-button" href="#/account" aria-current={page === 'account' ? 'page' : undefined}>{t('navAccount')}</a>
      <button type="button" className="text-button" onClick={onLogout}>{t('navLogout')}</button>
    </nav>}
    {!session && !restoring && <nav className="header-nav" aria-label={t('accountMenu')}>
      <a className="text-button" href="#/articles" aria-current={page === 'articles' ? 'page' : undefined}>{t('navNews')}</a>
      <a className="text-button" href="#/games" aria-current={page === 'games' || page === 'game-detail' ? 'page' : undefined}>{t('navGames')}</a>
      <a className="text-button" href="#/login" aria-current={page === 'login' ? 'page' : undefined}>{t('navLogin')}</a>
      <a className="text-button" href="#/signup" aria-current={page === 'signup' ? 'page' : undefined}>{t('navSignup')}</a>
    </nav>}
    <div className="header-preferences">
      {enabled && country && countries.length > 0 && <label className="preference-label">{t('regionSelect')}
        <select aria-label={t('regionSelect')} value={country} onChange={event => selectCountry(event.target.value)}>
          {countries.map(option => <option key={option.code} value={option.code}>{countryLabel(option.code, t)} · {option.currency}</option>)}
        </select>
      </label>}
      {loadFailed && <button type="button" className="text-button" title={t('regionLoadError')} onClick={retry}>{t('regionRetry')}</button>}
      <label className="preference-label">{t('languageSelect')}
        <select aria-label={t('languageSelect')} value={locale} onChange={event => setLocale(event.target.value === 'en' ? 'en' : 'ko')}>
          <option value="ko" lang="ko">한국어</option>
          <option value="en" lang="en">English</option>
        </select>
      </label>
    </div>
  </header>
}
