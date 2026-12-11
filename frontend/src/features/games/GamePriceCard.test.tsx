import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import GamePriceCard from './GamePriceCard'
import type { GamePrice } from './GamePriceCard'

const dealUrl = 'https://store.example.com/buy?ref=itad&coupon=A%2FB'
const snapshot: GamePrice = {
  gameId: 7, country: 'KR', status: 'AVAILABLE', currentPrice: 39800, regularPrice: 60000,
  currency: 'KRW', discountPercent: 34, shopName: '테스트 상점', dealUrl,
  fetchedAt: '2026-12-07T04:00:00Z', stale: false, enabled: true,
}
describe('게임 가격 카드', () => {
  it('기준 국가와 할인 가격, 출처, 원본 구매 주소를 표시한다', () => {
    render(<GamePriceCard data={snapshot} />)
    const card = within(screen.getByRole('region', { name: '가격·할인 정보' }))
    expect(card.getByText('₩39,800')).toBeInTheDocument()
    expect(card.getByText('₩60,000').tagName).toBe('DEL')
    expect(card.getByText('-34%')).toBeInTheDocument()
    for (const text of ['테스트 상점', '대한민국 (KR)', 'KRW']) expect(card.getByText(text)).toBeInTheDocument()
    expect(card.getByText(/13:00/)).toHaveAttribute('datetime', snapshot.fetchedAt)
    expect(card.getByRole('link', { name: '상점에서 보기 ↗' })).toHaveAttribute('href', dealUrl)
    expect(card.getByRole('link', { name: '상점에서 보기 ↗' })).toHaveAttribute('rel', 'noopener noreferrer')
    expect(card.getByRole('link', { name: '가격 출처 IsThereAnyDeal ↗' })).toHaveAttribute('href', 'https://isthereanydeal.com/')
  })

  it('명시적으로 무료인 게임은 할인 배지 없이 표시한다', () => {
    render(<GamePriceCard data={{ ...snapshot, currentPrice: 0, regularPrice: 0, discountPercent: 100 }} />)
    expect(screen.getByText('무료 플레이')).toBeInTheDocument()
    expect(screen.queryByText('-100%')).not.toBeInTheDocument()
  })

  it('가격 갱신 지연과 이전 가격을 표시하며 안전하지 않은 구매 주소를 생략한다', () => {
    render(<GamePriceCard data={{ ...snapshot, stale: true, dealUrl: 'http://store.example.com/buy' }} />)
    expect(screen.getByText('가격 갱신이 지연되어 마지막으로 확인한 가격을 표시합니다.')).toBeInTheDocument()
    expect(screen.getByText('₩39,800')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '상점에서 보기 ↗' })).not.toBeInTheDocument()
  })

  it('스토어별 오퍼에서 쿠폰·DRM·종료일을 표시하고 통화가 다르면 최저가 배지를 숨긴다', () => {
    const offers = [
      { shopId: 61, shopName: '테스트 Steam', currentPrice: 10000, regularPrice: 20000, currency: 'KRW', discountPercent: 50,
        voucher: 'SAVE10', drm: ['Steam'], expiryAt: '2027-01-01T12:00:00Z', dealUrl: 'https://store.example/steam' },
      { shopId: 35, shopName: '테스트 GOG', currentPrice: 12000, regularPrice: 20000, currency: 'KRW', discountPercent: 40,
        voucher: null, drm: ['GOG'], expiryAt: null, dealUrl: 'https://store.example/gog' },
      { shopId: 88, shopName: '미국 상점', currentPrice: 10, regularPrice: 20, currency: 'USD', discountPercent: 50,
        voucher: null, drm: [], expiryAt: null, dealUrl: 'https://store.example/us' },
      { shopId: 99, shopName: '잘못된 주소', currentPrice: 5, regularPrice: 10, currency: 'KRW', discountPercent: 50,
        voucher: null, drm: [], expiryAt: null, dealUrl: 'javascript:alert(1)' },
    ]
    render(<GamePriceCard data={{ ...snapshot, offerCount: 4, offers }} />)

    const table = screen.getByRole('table', { name: '스토어별 가격 비교' })
    expect(within(table).getAllByRole('row')).toHaveLength(4)
    expect(within(table).getByText('SAVE10')).toBeInTheDocument()
    expect(within(table).getByText('Steam')).toBeInTheDocument()
    expect(within(table).queryByText('최저가')).not.toBeInTheDocument()
    expect(within(table).queryByText('잘못된 주소')).not.toBeInTheDocument()
    expect(within(table).getByRole('link', { name: '테스트 Steam에서 보기' })).toHaveAttribute('href', 'https://store.example/steam')
    expect(within(table).getByRole('link', { name: '테스트 GOG에서 보기' })).toHaveAttribute('href', 'https://store.example/gog')
    expect(within(table).getByRole('link', { name: '미국 상점에서 보기' })).toHaveAttribute('href', 'https://store.example/us')
    expect(within(table).getByRole('time')).toHaveAttribute('datetime', '2027-01-01T12:00:00Z')
  })

  it('같은 통화에서는 가장 싼 오퍼를 표시하고 유효 오퍼가 없으면 표를 숨긴다', () => {
    const sameCurrency = [
      { shopId: 61, shopName: '테스트 Steam', currentPrice: 10000, regularPrice: 20000, currency: 'KRW', discountPercent: 50,
        voucher: null, drm: [], expiryAt: null, dealUrl: 'https://store.example/steam' },
      { shopId: 35, shopName: '테스트 GOG', currentPrice: 12000, regularPrice: 20000, currency: 'KRW', discountPercent: 40,
        voucher: null, drm: [], expiryAt: null, dealUrl: 'https://store.example/gog' },
    ]
    const { rerender } = render(<GamePriceCard data={{ ...snapshot, offerCount: 2, offers: sameCurrency }} />)
    expect(screen.getAllByText('최저가')).toHaveLength(1)

    rerender(<GamePriceCard data={{ ...snapshot, offerCount: 1, offers: [
      { ...sameCurrency[0], dealUrl: 'javascript:alert(1)' },
    ] }} />)
    expect(screen.queryByRole('table', { name: '스토어별 가격 비교' })).not.toBeInTheDocument()
  })

  it.each([
    ['NO_LISTING', '현재 기준 국가(KR)에서 확인된 판매 가격 정보가 없습니다.'],
    ['UNMAPPED', '가격 정보를 아직 연동하지 않았습니다.'],
    ['EXPIRED', '가격 정보의 유효 기간이 지났습니다. 다음 갱신 후 표시합니다.'],
  ] as const)('%s 상태에서는 가격을 표시하지 않는다', (status, message) => {
    render(<GamePriceCard data={{ ...snapshot, status, currentPrice: null, regularPrice: null }} />)
    expect(screen.getByText(message)).toBeInTheDocument()
    expect(screen.queryByText('무료 플레이')).not.toBeInTheDocument()
    expect(screen.queryByText('₩0')).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '상점에서 보기 ↗' })).not.toBeInTheDocument()
  })
})
