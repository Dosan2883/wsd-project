import type { Locale } from './types'

const localeTags = { ko: 'ko-KR', en: 'en-US' }
const timeZones = { ko: 'Asia/Seoul', en: 'UTC' }

export function formatDateTime(iso: string | null | undefined, locale: Locale) {
  const timestamp = iso ? Date.parse(iso) : NaN
  if (!Number.isFinite(timestamp)) return ''
  return new Intl.DateTimeFormat(localeTags[locale], {
    timeZone: timeZones[locale], dateStyle: 'medium', timeStyle: 'short', hourCycle: locale === 'ko' ? 'h23' : undefined,
  }).format(timestamp)
}

export function formatDate(iso: string | null | undefined, locale: Locale) {
  const timestamp = iso ? Date.parse(iso) : NaN
  if (!Number.isFinite(timestamp)) return ''
  const timeZone = iso && /^\d{4}-\d{2}-\d{2}$/.test(iso) ? 'UTC' : timeZones[locale]
  return new Intl.DateTimeFormat(localeTags[locale], { timeZone, dateStyle: 'medium' }).format(timestamp)
}

export function formatCurrency(amount: number, currency: string, locale: Locale) {
  try {
    return new Intl.NumberFormat(localeTags[locale], { style: 'currency', currency, maximumFractionDigits: 2 }).format(amount)
  } catch {
    return `${amount} ${currency}`
  }
}

export function formatNumber(amount: number, locale: Locale) {
  return new Intl.NumberFormat(localeTags[locale]).format(amount)
}
