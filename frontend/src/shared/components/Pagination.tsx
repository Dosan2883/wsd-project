import { useLocale } from '../i18n/LocaleContext'
import Icon from './Icon'
import type { IconName } from './Icon'
import { IconButton, IconLink } from './IconAction'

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
  const button = (target: number, text: string, icon: IconName, unavailable: boolean) => {
    if (unavailable && hrefForPage) {
      return <span className="pagination-link icon-only" aria-disabled="true" title={text}>
        <Icon name={icon} /><span className="sr-only">{text}</span>
      </span>
    }
    const href = hrefForPage?.(target)
    if (href) return <IconLink className="pagination-link" href={href} icon={icon} label={text} />
    return <IconButton icon={icon} label={text} disabled={disabled || unavailable}
      onClick={() => onPageChange?.(target)} />
  }

  return <nav className="pagination" aria-label={label}>
    {button(previous, previousLabel ?? t('paginationPrevious'), 'chevronLeft', page <= 0)}
    <span aria-current="page">{pageLabel?.(page, totalPages) ?? `${formatNumber(page + 1)} / ${formatNumber(Math.max(1, totalPages))}`}</span>
    {button(next, nextLabel ?? t('paginationNext'), 'chevronRight', page + 1 >= totalPages)}
  </nav>
}
