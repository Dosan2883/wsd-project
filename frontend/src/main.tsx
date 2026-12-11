import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import ErrorBoundary from './ErrorBoundary'
import { LocaleProvider } from './i18n/LocaleContext'
import { RegionProvider } from './RegionContext'
import './styles.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode><LocaleProvider><ErrorBoundary><RegionProvider><App /></RegionProvider></ErrorBoundary></LocaleProvider></StrictMode>,
)
