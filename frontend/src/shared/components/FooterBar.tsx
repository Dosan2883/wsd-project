import { useLocale } from '../i18n/LocaleContext'
import { countryLabel, useRegion } from '../contexts/RegionContext'
import Icon from './Icon'
import { IconButton } from './IconAction'

export default function FooterBar() {
  const { locale, setLocale, t } = useLocale()
  const { enabled, country, countries, selectCountry, loadFailed, retry } = useRegion()
  return <footer className="footer">
    <div className="footer-info">
      <span>© {new Date().getFullYear()} GAMELOG</span>
      <span>{t('footerTagline')}</span>
    </div>
    <div className="footer-preferences">
      {enabled && country && countries.length > 0 && <label className="header-pref" title={t('regionSelect')}>
        <Icon name="mapPin" /><span className="sr-only">{t('regionSelect')}</span>
        <select aria-label={t('regionSelect')} value={country} onChange={event => selectCountry(event.target.value)}>
          {countries.map(option => <option key={option.code} value={option.code}>{countryLabel(option.code, t)} · {option.currency}</option>)}
        </select>
      </label>}
      {loadFailed && <IconButton className="text-button" icon="refresh" label={t('regionRetry')} title={t('regionLoadError')} onClick={retry} />}
      <label className="header-pref" title={t('languageSelect')}>
        <Icon name="language" /><span className="sr-only">{t('languageSelect')}</span>
        <select aria-label={t('languageSelect')} value={locale} onChange={event => setLocale(event.target.value === 'en' ? 'en' : 'ko')}>
          <option value="ko" lang="ko">한국어</option>
          <option value="en" lang="en">English</option>
        </select>
      </label>
    </div>
  </footer>
}
