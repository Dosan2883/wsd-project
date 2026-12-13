import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError, toApiError } from '../../shared/api'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { IconButton } from '../../shared/components/IconAction'

export type SteamGame = { steamAppId: number; name: string }
type StorePage = { items: SteamGame[]; page: number; totalElements: number; hasNext: boolean }

export default function SteamGamePicker({ onSelect, onClose }: {
  onSelect: (game: SteamGame) => void
  onClose: () => void
}) {
  const { locale, t, formatNumber, showError } = useLocale()
  const [input, setInput] = useState('')
  const [search, setSearch] = useState({ q: '', page: 0 })
  const [result, setResult] = useState<StorePage | null>(null)
  const [error, setError] = useState<ApiError | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    const params = new URLSearchParams({ q: search.q, page: String(search.page), language: locale })
    api<StorePage>(`/games/steam?${params}`, { signal: controller.signal }).then(page => {
      if (!controller.signal.aborted) setResult(page)
    }).catch((caught: unknown) => {
      if (controller.signal.aborted) return
      setError(toApiError(caught, ''))
    })
    return () => controller.abort()
  }, [search, locale])

  function load(q: string, page: number) {
    setResult(null)
    setError(null)
    setSearch({ q, page })
  }

  function submit(event: FormEvent) {
    event.preventDefault()
    load(input.trim(), 0)
  }

  return <section className="steam-picker" id="steam-picker" aria-labelledby="steam-picker-title">
    <div className="steam-picker-heading">
      <h2 id="steam-picker-title">{t('steamPickerHeading')}</h2>
      <IconButton className="text-button" icon="close" label={t('steamPickerClose')} onClick={onClose} />
    </div>
    <form onSubmit={submit} role="search" aria-label={t('steamPickerSearchLabel')}>
      <label htmlFor="steam-game-name">{t('steamPickerGameName')}</label>
      <div className="steam-picker-search">
        <input id="steam-game-name" type="search" value={input} maxLength={100} onChange={event => setInput(event.target.value)} />
        <IconButton type="submit" icon="search" label={t('steamPickerSearch')} />
      </div>
    </form>
    {error ? <div className="steam-picker-status">
      <p className="error" role="alert">{showError(error, 'steamPickerLoadError')}</p>
      <IconButton icon="refresh" label={t('steamPickerRetry')} onClick={() => load(search.q, search.page)} />
    </div> : !result ? <p className="steam-picker-status" role="status">{t('steamPickerLoading')}</p> : <>
      {result.items.length > 0 ? <ul className="steam-picker-results" aria-label={t('steamPickerResults')}>
        {result.items.map(game => <li key={game.steamAppId}>
          <button type="button" onClick={() => onSelect(game)}>{game.name}</button>
        </li>)}
      </ul> : <p className="steam-picker-status" role="status">{t('steamPickerEmpty')}</p>}
      {(result.page > 0 || result.hasNext) && <nav className="pagination steam-picker-pagination" aria-label={t('steamPickerPagination')}>
        <IconButton icon="chevronLeft" label={t('steamPickerPrevious')} disabled={result.page === 0} onClick={() => load(search.q, result.page - 1)} />
        <span aria-current="page">{t('paginationPage', { page: formatNumber(result.page + 1) })}</span>
        <IconButton icon="chevronRight" label={t('steamPickerNext')} disabled={!result.hasNext} onClick={() => load(search.q, result.page + 1)} />
      </nav>}
    </>}
  </section>
}
