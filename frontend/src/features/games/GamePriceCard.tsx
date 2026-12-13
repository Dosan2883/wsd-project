import { useId } from 'react'
import { safeHttpsLink } from '../../shared/articles'
import { countryLabel } from '../../shared/contexts/RegionContext'
import { useLocale } from '../../shared/i18n/LocaleContext'
import type { Translate } from '../../shared/i18n/types'
import { IconLink } from '../../shared/components/IconAction'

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
    <div className="price-summary-row">
      <strong>{amounts.free ? t('priceFree') : amounts.current}</strong>
      {(price.discountPercent ?? 0) > 0 && <span className="badge">-{formatNumber(price.discountPercent!)}%</span>}
    </div>
    {(price.shopName || otherShops > 0 || price.stale) && <div className="price-summary-meta">
      {price.shopName && <span>{price.shopName}</span>}
      {otherShops > 0 && <span>{t(otherShops === 1 ? 'offerOneMoreShop' : 'offerMoreShops', { count: formatNumber(otherShops) })}</span>}
      {price.stale && <span>{t('priceStale')}</span>}
    </div>}
  </> : <span>{priceMessage(price, t)}</span>}</div>
}

function StoreOffers({ offers }: { offers: StoreOffer[] }) {
  const { t, formatCurrency, formatDateTime, formatNumber } = useLocale()
  const heading = useId()
  const validOffers: { offer: StoreOffer; prices: NonNullable<ReturnType<typeof formatPrices>>; deal: string }[] = []
  for (const offer of offers) {
    const prices = formatPrices(offer, formatCurrency)
    const deal = safeHttpsLink(offer.dealUrl)
    if (prices && deal) validOffers.push({ offer, prices, deal })
  }
  if (validOffers.length === 0) return null
  const sameCurrency = validOffers.every(item => item.offer.currency === validOffers[0].offer.currency)

  return <section className="game-store-prices" aria-labelledby={heading}>
    <h3 id={heading}>{t('offerHeading')}</h3>
    <p className="field-help">{t('offerPurchaseHint')}</p>
    <div className="game-store-scroll" role="region" aria-label={t('offerHeading')} tabIndex={0}>
      <table aria-labelledby={heading}>
        <thead><tr>
          <th scope="col">{t('priceShop')}</th><th scope="col">{t('offerCurrent')}</th>
          <th scope="col">{t('priceRegular')}</th><th scope="col">{t('offerDiscount')}</th>
          <th scope="col">{t('offerPurchase')}</th>
        </tr></thead>
        <tbody>{validOffers.map(({ offer, prices, deal }, index) => {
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
              <IconLink className="filter-button" icon="external" label={t('offerVisitShop', { shop: offer.shopName })}
                href={deal} target="_blank" rel="noopener noreferrer" />
              {offer.voucher && <p className="field-help">{t('offerVoucher')} <code>{offer.voucher}</code></p>}
              {endsAt && <p className="field-help">{t('offerEnds')} <time dateTime={offer.expiryAt ?? undefined}>{endsAt}</time></p>}
            </td>
          </tr>
        })}</tbody>
      </table>
    </div>
  </section>
}

export default function GamePriceCard({ data }: { data: GamePrice }) {
  const { t, formatCurrency, formatDateTime, formatNumber } = useLocale()
  const titleId = useId()
  const price = data
  const amounts = price.enabled && price.status === 'AVAILABLE' ? formatPrices(price, formatCurrency) : null
  const dealUrl = safeHttpsLink(price?.dealUrl)
  const updatedAt = formatDateTime(price?.fetchedAt, true)

  return <section className="game-price-card" aria-labelledby={titleId}>
    <div className="list-summary"><h2 id={titleId}>{t('priceTitle')}</h2>
      {price.enabled && <IconLink icon="info" label={t('priceSource')} href="https://isthereanydeal.com/" target="_blank" rel="noopener noreferrer" />}
    </div>
    {amounts ? <>
      <div className="game-price-main">
        <div className="game-price-figures">
          {amounts.free ? <strong className="game-price-amount">{t('priceFree')}</strong> : <>
            <div className="game-price-current">
              <span className="game-price-label">{t('priceCurrent')}</span>
              <strong className="game-price-amount">{amounts.current}</strong>
              {price.discountPercent !== null && price.discountPercent > 0 && <span className="badge">-{formatNumber(price.discountPercent)}%</span>}
            </div>
            {amounts.regular && (price.discountPercent ?? 0) > 0 && <span className="game-price-label">{t('priceRegular')} <del>{amounts.regular}</del></span>}
          </>}
        </div>
        {dealUrl && <IconLink className="filter-button game-price-link" icon="cart" label={t('priceShopLink')} href={dealUrl} target="_blank" rel="noopener noreferrer" />}
      </div>
      <dl className="game-price-meta">
        {price.shopName && <div><dt>{t('priceShop')}</dt><dd>{price.shopName}</dd></div>}
        {typeof price.historicalLow === 'number' && Number.isFinite(price.historicalLow) && price.historicalLow >= 0
          && price.historicalLowCurrency && /^[A-Z]{3}$/.test(price.historicalLowCurrency)
          && <div><dt>{t('priceHistoryLow')}</dt><dd>{formatCurrency(price.historicalLow, price.historicalLowCurrency)}</dd></div>}
        <div><dt>{t('priceCountry')}</dt><dd>{countryLabel(price.country, t)}</dd></div>
        <div><dt>{t('priceCurrency')}</dt><dd>{price.currency}</dd></div>
        {updatedAt && <div><dt>{t('priceUpdated')}</dt><dd><time dateTime={price.fetchedAt ?? undefined}>{updatedAt}</time></dd></div>}
      </dl>
      {price.stale && <p className="notice">{t('priceStaleNotice')}</p>}
      {price.offers && price.offers.length > 0 && <StoreOffers offers={price.offers} />}
    </> : <p className="game-price-message" aria-live="polite">{priceMessage(price, t)}</p>}
  </section>
}
