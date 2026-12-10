import { createContext, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { ko } from './ko'
import { en } from './en'
import { errorMessage, validationFields } from './errorMessages'
import { formatCurrency, formatDate, formatDateTime, formatNumber } from './formatters'
import type { Locale, MessageKey, Translate } from './types'

const localeKey = 'gamelog.locale'
const dictionaries = { ko, en }

function initialLocale(): Locale {
  try {
    const saved = sessionStorage.getItem(localeKey)
    if (saved === 'ko' || saved === 'en') return saved
  } catch { /* 저장소를 사용할 수 없으면 브라우저 설정을 따른다. */ }
  return navigator.language.toLowerCase().startsWith('en') ? 'en' : 'ko'
}

function localeFunctions(locale: Locale) {
  const t: Translate = (key, params) => dictionaries[locale][key].replace(/\{(\w+)\}/g,
    (placeholder, name: string) => String(params?.[name] ?? placeholder))
  return {
    locale, t,
    timeZoneLabel: t('timeZoneLabel'),
    formatDateTime: (iso?: string | null, includeZone = locale === 'en') => {
      const formatted = formatDateTime(iso, locale)
      return formatted && includeZone ? `${formatted} (${t('timeZoneLabel')})` : formatted
    },
    formatDate: (iso?: string | null) => formatDate(iso, locale),
    formatCurrency: (amount: number, currency: string) => formatCurrency(amount, currency, locale),
    formatNumber: (amount: number) => formatNumber(amount, locale),
    showError: (error: unknown, fallback: MessageKey) => errorMessage(error, fallback, locale, t),
    showFields: (fields: Record<string, string>) => validationFields(fields, locale, t),
  }
}

const LocaleContext = createContext({ ...localeFunctions('ko'), setLocale: (_locale: Locale) => {} })

export function LocaleProvider({ children }: { children: ReactNode }) {
  const [locale, setLocale] = useState(initialLocale)
  const value = useMemo(() => ({ ...localeFunctions(locale), setLocale }), [locale])

  useEffect(() => {
    document.documentElement.lang = locale
    document.title = value.t('documentTitle')
    try { sessionStorage.setItem(localeKey, locale) } catch { /* 현재 화면에서는 언어 선택을 유지한다. */ }
  }, [locale, value])

  return <LocaleContext.Provider value={value}>{children}</LocaleContext.Provider>
}

export function useLocale() {
  return useContext(LocaleContext)
}
