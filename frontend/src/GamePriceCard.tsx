import { useEffect, useId, useState } from 'react'
import { api } from './api'
import { koreanDate, safeHttpsLink } from './articles'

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
}

function priceMessage(price: GamePrice | null | undefined) {
  if (price === undefined) return '가격 정보를 불러오는 중입니다…'
  if (price === null) return '가격 정보를 불러오지 못했습니다.'
  if (!price.enabled) return '가격 정보 연동이 비활성화되어 있습니다.'
  switch (price.status) {
    case 'NO_LISTING': return `현재 기준 국가(${price.country})에서 확인된 판매 가격 정보가 없습니다.`
    case 'UNMAPPED': return '가격 정보를 아직 연동하지 않았습니다.'
    case 'EXPIRED': return '가격 정보의 유효 기간이 지났습니다. 다음 갱신 후 표시합니다.'
    default: return '현재 가격 정보를 확인할 수 없습니다.'
  }
}

function formatPrices(price: GamePrice) {
  if (price.currentPrice === null || !Number.isFinite(price.currentPrice) || price.currentPrice < 0 || !price.currency
    || !/^[A-Z]{3}$/.test(price.currency)) return null

  const formatter = new Intl.NumberFormat('ko-KR', { style: 'currency', currency: price.currency, maximumFractionDigits: 2 })
  const regular = price.regularPrice
  return {
    current: formatter.format(price.currentPrice),
    regular: regular !== null && Number.isFinite(regular) && regular >= 0 ? formatter.format(regular) : null,
    free: price.currentPrice === 0 && regular === 0,
  }
}

export function GamePriceSummary({ price }: { price: GamePrice }) {
  const amounts = price.enabled && price.status === 'AVAILABLE' ? formatPrices(price) : null
  return <div className="game-price-summary">{amounts ? <>
    <strong>{amounts.free ? '무료 플레이' : amounts.current}</strong>
    {(price.discountPercent ?? 0) > 0 && <span className="badge">-{price.discountPercent}%</span>}
    {price.shopName && <span>{price.shopName}</span>}
    {price.stale && <span>마지막 확인 가격</span>}
  </> : <span>{priceMessage(price)}</span>}</div>
}

export default function GamePriceCard({ gameId, data }: { gameId: number; data?: GamePrice }) {
  const titleId = useId()
  const [price, setPrice] = useState<GamePrice | null | undefined>(data)

  useEffect(() => {
    if (data !== undefined) { setPrice(data); return }
    const controller = new AbortController()
    setPrice(undefined)
    void api<GamePrice>(`/games/${gameId}/prices`, { signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setPrice(result)
    }, () => {
      if (!controller.signal.aborted) setPrice(null)
    })
    return () => controller.abort()
  }, [gameId, data])

  const amounts = price?.enabled && price.status === 'AVAILABLE' ? formatPrices(price) : null
  const dealUrl = safeHttpsLink(price?.dealUrl) ? price?.dealUrl : null
  const updatedAt = price?.fetchedAt && Number.isFinite(Date.parse(price.fetchedAt)) ? price.fetchedAt : null

  return <section className="game-price-card" aria-labelledby={titleId}>
    <div className="list-summary"><h2 id={titleId}>가격·할인 정보</h2>
      {price?.enabled && <a className="text-button" href="https://isthereanydeal.com/" target="_blank" rel="noopener noreferrer">가격 출처 IsThereAnyDeal ↗</a>}
    </div>
    {price && amounts ? <>
      <div className="game-price-main">
        {amounts.free ? <strong className="game-price-amount">무료 플레이</strong> : <>
          <span className="game-price-label">현재 최저가</span><strong className="game-price-amount">{amounts.current}</strong>
          {amounts.regular && (price.discountPercent ?? 0) > 0 && <span className="game-price-label">정가 <del>{amounts.regular}</del></span>}
          {price.discountPercent !== null && price.discountPercent > 0 && <span className="badge">-{price.discountPercent}%</span>}
        </>}
        {dealUrl && <a className="filter-button game-price-link" href={dealUrl} target="_blank" rel="noopener noreferrer">상점에서 보기 ↗</a>}
      </div>
      <dl className="game-price-meta">
        {price.shopName && <div><dt>판매 상점</dt><dd>{price.shopName}</dd></div>}
        {typeof price.historicalLow === 'number' && Number.isFinite(price.historicalLow) && price.historicalLow >= 0
          && price.historicalLowCurrency && /^[A-Z]{3}$/.test(price.historicalLowCurrency)
          && <div><dt>역대 최저가</dt><dd>{new Intl.NumberFormat('ko-KR', { style: 'currency', currency: price.historicalLowCurrency, maximumFractionDigits: 2 }).format(price.historicalLow)}</dd></div>}
        <div><dt>기준 국가</dt><dd>{price.country}</dd></div>
        <div><dt>통화</dt><dd>{price.currency}</dd></div>
        {updatedAt && <div><dt>마지막 갱신</dt><dd><time dateTime={updatedAt}>{koreanDate(updatedAt)}</time> (한국 시간)</dd></div>}
      </dl>
      {price.stale && <p className="notice">가격 갱신이 지연되어 마지막으로 확인한 가격을 표시합니다.</p>}
    </> : <p className="game-price-message" aria-live="polite">{priceMessage(price)}</p>}
  </section>
}
