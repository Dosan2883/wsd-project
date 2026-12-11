import { Component } from 'react'
import type { ReactNode } from 'react'
import { useLocale } from '../i18n/LocaleContext'

type Props = { children: ReactNode; message: string; reloadLabel: string }
type State = { failed: boolean }

class Boundary extends Component<Props, State> {
  state: State = { failed: false }

  static getDerivedStateFromError(): State {
    return { failed: true }
  }

  render() {
    if (this.state.failed) {
      return <main className="news-layout" role="alert">
        <p className="error">{this.props.message}</p>
        <button type="button" className="filter-button" onClick={() => window.location.reload()}>{this.props.reloadLabel}</button>
      </main>
    }
    return this.props.children
  }
}

export default function ErrorBoundary({ children }: { children: ReactNode }) {
  const { t } = useLocale()
  return <Boundary message={t('appRenderError')} reloadLabel={t('appReload')}>{children}</Boundary>
}
