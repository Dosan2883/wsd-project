import { useEffect, useId, useState } from 'react'
import { api, ApiError, toApiError } from './api'
import { safeHttpsLink } from './articles'
import { useLocale } from './i18n/LocaleContext'
import type { Translate } from './i18n/types'
import { useRegion } from './RegionContext'

type StoreOffer = {
  shopId: number
  shopName: string
  currentPrice: number
  regularPrice: number
  currency: string
  discountPercent: number
  voucher: string | null
  drm: string[]
  expiryAt: string | null
  dealUrl: string
}

export type GamePrice = {
  gameId: number
  country: string
  status: 'AVAILABLE' | 'NO_LISTING' | 'UNMAPPED' | 'FAILED' | 'EXPIRED'
  currentPrice: number | null
  regularPrice: number | null
  currency: string | null
  discountPercent: number | null
  shopName: string | null
  dealUrl: string | null
  historicalLow?: number | null
  historicalLowCurrency?: string | null
  fetchedAt: string | null
  stale: boolean
  enabled: boolean
  offerCount?: number
  offers?: StoreOffer[]
}

function priceMessage(price: GamePrice | null | undefined, t: Translate) {
  if (price === undefined) return t('priceLoading')
  if (price === null) return t('priceError')
  if (!price.enabled) return t('priceDisabled')
  switch (price.status) {
    case 'NO_LISTING': return t('priceNoListing', { country: price.country })
    case 'UNMAPPED': return t('priceUnmapped')
    case 'EXPIRED': return t('priceExpired')
    default: return t('priceUnavailable')
  }
}

export function cachedPriceNeedsRefresh(price: GamePrice) {
  return price.enabled && (price.status === 'UNMAPPED' || price.status === 'FAILED' || price.status === 'EXPIRED')
}

function formatPrices(price: Pick<GamePrice, 'currentPrice' | 'regularPrice' | 'currency'>,
                      formatCurrency: (amount: number, currency: string) => string) {
  if (price.currentPrice === null || !Number.isFinite(price.currentPrice) || price.currentPrice < 0 || !price.currency
    || !/^[A-Z]{3}$/.test(price.currency)) return null

  const regular = price.regularPrice
  return {
    current: formatCurrency(price.currentPrice, price.currency),
    regular: regular !== null && Number.isFinite(regular) && regular >= 0 ? formatCurrency(regular, price.currency) : null,
    free: price.currentPrice === 0 && regular === 0,
  }
}

export function GamePriceSummary({ price }: { price: GamePrice }) {
  const { t, formatCurrency, formatNumber } = useLocale()
  const amounts = price.enabled && price.status === 'AVAILABLE' ? formatPrices(price, formatCurrency) : null
  const otherShops = (price.offerCount ?? 0) - 1
  return <div className="game-price-summary">{amounts ? <>
    <strong>{amounts.free ? t('priceFree') : amounts.current}</strong>
    {(price.discountPercent ?? 0) > 0 && <span className="badge">-{formatNumber(price.discountPercent!)}%</span>}
    {price.shopName && <span>{price.shopName}</span>}
    {otherShops > 0 && <span>{t(otherShops === 1 ? 'offerOneMoreShop' : 'offerMoreShops', { count: formatNumber(otherShops) })}</span>}
    {price.stale && <span>{t('priceStale')}</span>}
  </> : <span>{priceMessage(price, t)}</span>}</div>
}

function StoreOffers({ offers }: { offers: StoreOffer[] }) {
  const { t, formatCurrency, formatDateTime, formatNumber } = useLocale()
  const heading = useId()
  const sameCurrency = offers.every(offer => offer.currency === offers[0].currency)

  return <section className="game-store-prices" aria-labelledby={heading}>
    <h3 id={heading}>{t('offerHeading')}</h3>
    <p className="field-help">{t('offerPurchaseHint')}</p>
    <div className="game-store-scroll" role="region" aria-labelledby={heading} tabIndex={0}>
      <table aria-labelledby={heading}>
        <thead><tr>
          <th scope="col">{t('priceShop')}</th><th scope="col">{t('offerCurrent')}</th>
          <th scope="col">{t('priceRegular')}</th><th scope="col">{t('offerDiscount')}</th>
          <th scope="col">{t('offerPurchase')}</th>
        </tr></thead>
        <tbody>{offers.map((offer, index) => {
          const prices = formatPrices(offer, formatCurrency)
          if (!prices) return null
          const deal = safeHttpsLink(offer.dealUrl)
          const endsAt = formatDateTime(offer.expiryAt, true)
          return <tr key={offer.shopId}>
            <th scope="row">
              <strong>{offer.shopName}</strong>
              <div className="game-store-badges">
                {index === 0 && sameCurrency && <span className="badge">{t('offerLowest')}</span>}
                {offer.drm.map(drm => <span className="badge" key={drm}>{drm}</span>)}
              </div>
            </th>
            <td>{prices.free ? t('priceFree') : prices.current}</td>
            <td>{prices.regular}</td>
            <td>{formatNumber(offer.discountPercent)}%</td>
            <td>
              {deal && <a className="text-button" href={offer.dealUrl} target="_blank" rel="noopener noreferrer"
                aria-label={t('offerVisitShop', { shop: offer.shopName })}>{t('priceShopLink')}</a>}
              {offer.voucher && <p className="field-help">{t('offerVoucher')} <code>{offer.voucher}</code></p>}
              {endsAt && <p className="field-help">{t('offerEnds')} <time dateTime={offer.expiryAt ?? undefined}>{endsAt}</time></p>}
            </td>
          </tr>
        })}</tbody>
      </table>
    </div>
  </section>
}

export default function GamePriceCard({ gameId, data }: { gameId: number; data?: GamePrice }) {
  const { t, formatCurrency, formatDateTime, formatNumber, showError } = useLocale()
  const { country, countries, ready } = useRegion()
  const titleId = useId()
  const [fetchedPrice, setFetchedPrice] = useState<GamePrice | undefined>()
  const [error, setError] = useState<ApiError | null>(null)
  const query = country && countries.length ? `?${new URLSearchParams({ country })}` : ''

  useEffect(() => {
    if (data !== undefined || !ready) return
    const controller = new AbortController()
    setFetchedPrice(undefined)
    setError(null)
    void api<GamePrice>(`/games/${gameId}/prices${query}`, { signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setFetchedPrice(result)
    }, caught => {
      if (!controller.signal.aborted) setError(toApiError(caught, ''))
    })
    return () => controller.abort()
  }, [gameId, data, query, ready])

  const price = data ?? fetchedPrice
  const amounts = price?.enabled && price.status === 'AVAILABLE' ? formatPrices(price, formatCurrency) : null
  const dealUrl = safeHttpsLink(price?.dealUrl) ? price?.dealUrl : null
  const updatedAt = formatDateTime(price?.fetchedAt, true)

  return <section className="game-price-card" aria-labelledby={titleId}>
    <div className="list-summary"><h2 id={titleId}>{t('priceTitle')}</h2>
      {price?.enabled && <a className="text-button" href="https://isthereanydeal.com/" target="_blank" rel="noopener noreferrer">{t('priceSource')}</a>}
    </div>
    {price && amounts ? <>
      <div className="game-price-main">
        {amounts.free ? <strong className="game-price-amount">{t('priceFree')}</strong> : <>
          <span className="game-price-label">{t('priceCurrent')}</span><strong className="game-price-amount">{amounts.current}</strong>
          {amounts.regular && (price.discountPercent ?? 0) > 0 && <span className="game-price-label">{t('priceRegular')} <del>{amounts.regular}</del></span>}
          {price.discountPercent !== null && price.discountPercent > 0 && <span className="badge">-{formatNumber(price.discountPercent)}%</span>}
        </>}
        {dealUrl && <a className="filter-button game-price-link" href={dealUrl} target="_blank" rel="noopener noreferrer">{t('priceShopLink')}</a>}
      </div>
      <dl className="game-price-meta">
        {price.shopName && <div><dt>{t('priceShop')}</dt><dd>{price.shopName}</dd></div>}
        {typeof price.historicalLow === 'number' && Number.isFinite(price.historicalLow) && price.historicalLow >= 0
          && price.historicalLowCurrency && /^[A-Z]{3}$/.test(price.historicalLowCurrency)
          && <div><dt>{t('priceHistoryLow')}</dt><dd>{formatCurrency(price.historicalLow, price.historicalLowCurrency)}</dd></div>}
        <div><dt>{t('priceCountry')}</dt><dd>{price.country}</dd></div>
        <div><dt>{t('priceCurrency')}</dt><dd>{price.currency}</dd></div>
        {updatedAt && <div><dt>{t('priceUpdated')}</dt><dd><time dateTime={price.fetchedAt ?? undefined}>{updatedAt}</time></dd></div>}
      </dl>
      {price.stale && <p className="notice">{t('priceStaleNotice')}</p>}
      {price.offers && price.offers.length > 0 && <StoreOffers offers={price.offers} />}
    </> : <p className="game-price-message" aria-live="polite">{error && !data ? showError(error, 'priceError') : priceMessage(price, t)}</p>}
  </section>
}
