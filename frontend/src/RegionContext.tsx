import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { api } from './api'
import type { MessageKey, Translate } from './i18n/types'

type Country = { code: string; currency: string }
type PriceCountries = { enabled: boolean; defaultCountry: string; countries: Country[] }
type Region = {
  enabled: boolean
  country: string | null
  countries: Country[]
  ready: boolean
  loadFailed: boolean
  selectCountry: (country: string) => void
  retry: () => void
}

const countryKey = 'gamelog.country'
const NO_COUNTRIES: Country[] = []
const RegionContext = createContext<Region>({
  enabled: true, country: 'KR', countries: [], ready: true, loadFailed: false, selectCountry: () => {}, retry: () => {},
})

function readHashRoute(url: URL) {
  const hash = url.hash.slice(1)
  const queryStart = hash.indexOf('?')
  return {
    path: queryStart < 0 ? hash : hash.slice(0, queryStart),
    params: new URLSearchParams(queryStart < 0 ? '' : hash.slice(queryStart + 1)),
  }
}

function readUrlCountry() {
  const url = new URL(window.location.href)
  return (url.searchParams.get('country') ?? readHashRoute(url).params.get('country'))?.trim().toUpperCase() ?? null
}

function readSavedCountry() {
  try { return sessionStorage.getItem(countryKey) } catch { return null }
}

function validCountries(config: PriceCountries) {
  return typeof config?.enabled === 'boolean' && Array.isArray(config?.countries) && config.countries.every(country =>
    /^[A-Z]{2}$/.test(country?.code) && /^[A-Z]{3}$/.test(country?.currency))
    && config.countries.some(country => country.code === config.defaultCountry)
}

export function RegionProvider({ children }: { children: ReactNode }) {
  const [config, setConfig] = useState<PriceCountries | null>(null)
  const [ready, setReady] = useState(false)
  const [revision, setRevision] = useState(0)
  const [savedCountry, setSavedCountry] = useState(readSavedCountry)
  const [urlCountry, setUrlCountry] = useState(readUrlCountry)

  useEffect(() => {
    const controller = new AbortController()
    setConfig(null)
    const timer = window.setTimeout(() => {
      controller.abort()
      setConfig(null)
      setReady(true)
    }, 5000)
    api<PriceCountries>('/prices/countries', { signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setConfig(validCountries(result) ? result : null)
    }).catch(() => {
      if (!controller.signal.aborted) setConfig(null)
    }).finally(() => {
      window.clearTimeout(timer)
      if (!controller.signal.aborted) setReady(true)
    })
    return () => { window.clearTimeout(timer); controller.abort() }
  }, [revision])

  useEffect(() => {
    const syncUrl = () => setUrlCountry(readUrlCountry())
    window.addEventListener('hashchange', syncUrl)
    window.addEventListener('popstate', syncUrl)
    return () => {
      window.removeEventListener('hashchange', syncUrl)
      window.removeEventListener('popstate', syncUrl)
    }
  }, [])

  const enabled = config?.enabled ?? false
  const countries = enabled ? config?.countries ?? NO_COUNTRIES : NO_COUNTRIES
  const country = enabled ? [urlCountry, savedCountry, config?.defaultCountry]
    .find(code => code && countries.some(option => option.code === code)) ?? null : null

  useEffect(() => {
    if (!country) return
    setSavedCountry(country)
    try { sessionStorage.setItem(countryKey, country) } catch { /* 현재 탭의 지역 선택은 메모리에 남는다. */ }
  }, [country])

  const selectCountry = useCallback((code: string) => {
    if (!config?.enabled || !config.countries.some(option => option.code === code)) return
    const url = new URL(window.location.href)
    const route = readHashRoute(url)
    if (route.params.has('country')) {
      route.params.set('country', code)
      url.hash = `${route.path}?${route.params}`
    }
    if (url.searchParams.has('country')) url.searchParams.set('country', code)
    if (url.href !== window.location.href) window.history.replaceState(window.history.state, '', url)
    setUrlCountry(readUrlCountry())
    setSavedCountry(code)
  }, [config])

  const retry = useCallback(() => { setReady(false); setRevision(current => current + 1) }, [])
  const value = useMemo(() => ({ enabled, country, countries, ready, loadFailed: ready && !config, selectCountry, retry }),
    [enabled, country, countries, ready, config, selectCountry, retry])
  return <RegionContext.Provider value={value}>{children}</RegionContext.Provider>
}

export function useRegion() {
  return useContext(RegionContext)
}

const countryNames: Record<string, MessageKey> = {
  KR: 'countryKR', US: 'countryUS', JP: 'countryJP', GB: 'countryGB', DE: 'countryDE', CA: 'countryCA', AU: 'countryAU',
}

export function countryLabel(country: string, t: Translate) {
  return Object.hasOwn(countryNames, country) ? `${t(countryNames[country])} (${country})` : country
}
