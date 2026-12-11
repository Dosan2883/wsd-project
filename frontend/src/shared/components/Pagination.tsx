import { useLocale } from '../i18n/LocaleContext'

type Props = {
  page: number
  totalPages: number
  label: string
  onPageChange?: (page: number) => void
  hrefForPage?: (page: number) => string
  disabled?: boolean
  pageLabel?: (page: number, totalPages: number) => string
  previousLabel?: string
  nextLabel?: string
}

export default function Pagination({ page, totalPages, label, onPageChange, hrefForPage, disabled = false,
  pageLabel, previousLabel, nextLabel }: Props) {
  const { t, formatNumber } = useLocale()
  const previous = page - 1
  const next = page + 1
  const button = (target: number, text: string, unavailable: boolean) => {
    if (unavailable && hrefForPage) return <span aria-disabled="true">{text}</span>
    const href = hrefForPage?.(target)
    if (href) return <a href={href}>{text}</a>
    return <button className="filter-button" type="button" disabled={disabled || unavailable}
      onClick={() => onPageChange?.(target)}>{text}</button>
  }

  return <nav className="pagination" aria-label={label}>
    {button(previous, previousLabel ?? t('paginationPrevious'), page <= 0)}
    <span aria-current="page">{pageLabel?.(page, totalPages) ?? `${formatNumber(page + 1)} / ${formatNumber(Math.max(1, totalPages))}`}</span>
    {button(next, nextLabel ?? t('paginationNext'), page + 1 >= totalPages)}
  </nav>
}
