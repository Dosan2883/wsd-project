import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import ErrorBoundary from './shared/components/ErrorBoundary'
import { LocaleProvider } from './shared/i18n/LocaleContext'
import { RegionProvider } from './shared/contexts/RegionContext'
import './styles.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode><LocaleProvider><ErrorBoundary><RegionProvider><App /></RegionProvider></ErrorBoundary></LocaleProvider></StrictMode>,
)
