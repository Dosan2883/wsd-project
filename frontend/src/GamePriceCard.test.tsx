import { render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import GamePriceCard from './GamePriceCard'

const dealUrl = 'https://store.example.com/buy?ref=itad&coupon=A%2FB'
const snapshot = {
  gameId: 7, country: 'KR', status: 'AVAILABLE', currentPrice: 39800, regularPrice: 60000,
  currency: 'KRW', discountPercent: 34, shopName: '테스트 상점', dealUrl,
  fetchedAt: '2026-12-07T04:00:00Z', stale: false, enabled: true,
}
const reply = (body: unknown, status = 200) => ({ ok: status === 200, status, json: async () => body }) as Response

beforeEach(() => vi.stubGlobal('fetch', vi.fn(async () => reply(snapshot))))
afterEach(() => vi.unstubAllGlobals())

describe('게임 가격 카드', () => {
  it('기준 국가와 할인 가격, 출처, 원본 구매 주소를 표시한다', async () => {
    render(<GamePriceCard gameId={7} />)
    const card = within(screen.getByRole('region', { name: '가격·할인 정보' }))
    expect(await card.findByText('₩39,800')).toBeInTheDocument()
    expect(card.getByText('₩60,000').tagName).toBe('DEL')
    expect(card.getByText('-34%')).toBeInTheDocument()
    for (const text of ['테스트 상점', 'KR', 'KRW']) expect(card.getByText(text)).toBeInTheDocument()
    expect(card.getByText(/13:00/)).toHaveAttribute('datetime', snapshot.fetchedAt)
    expect(card.getByRole('link', { name: '상점에서 보기 ↗' })).toHaveAttribute('href', dealUrl)
    expect(card.getByRole('link', { name: '상점에서 보기 ↗' })).toHaveAttribute('rel', 'noopener noreferrer')
    expect(card.getByRole('link', { name: '가격 출처 IsThereAnyDeal ↗' })).toHaveAttribute('href', 'https://isthereanydeal.com/')
  })

  it('명시적으로 무료인 게임은 할인 배지 없이 표시한다', async () => {
    vi.mocked(fetch).mockResolvedValueOnce(reply({ ...snapshot, currentPrice: 0, regularPrice: 0, discountPercent: 100 }))
    render(<GamePriceCard gameId={7} />)
    expect(await screen.findByText('무료 플레이')).toBeInTheDocument()
    expect(screen.queryByText('-100%')).not.toBeInTheDocument()
  })

  it('가격 갱신 지연과 이전 가격을 표시하며 안전하지 않은 구매 주소를 생략한다', async () => {
    vi.mocked(fetch).mockResolvedValueOnce(reply({ ...snapshot, stale: true, dealUrl: 'http://store.example.com/buy' }))
    render(<GamePriceCard gameId={7} />)
    expect(await screen.findByText('가격 갱신이 지연되어 마지막으로 확인한 가격을 표시합니다.')).toBeInTheDocument()
    expect(screen.getByText('₩39,800')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '상점에서 보기 ↗' })).not.toBeInTheDocument()
  })

  it.each([
    ['NO_LISTING', '현재 기준 국가(KR)에서 확인된 판매 가격 정보가 없습니다.'],
    ['UNMAPPED', '가격 정보를 아직 연동하지 않았습니다.'],
    ['EXPIRED', '가격 정보의 유효 기간이 지났습니다. 다음 갱신 후 표시합니다.'],
  ])('%s 상태에서는 가격을 표시하지 않는다', async (status, message) => {
    vi.mocked(fetch).mockResolvedValueOnce(reply({ ...snapshot, status, currentPrice: null, regularPrice: null }))
    render(<GamePriceCard gameId={7} />)
    expect(await screen.findByText(message)).toBeInTheDocument()
    expect(screen.queryByText('무료 플레이')).not.toBeInTheDocument()
    expect(screen.queryByText('₩0')).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '상점에서 보기 ↗' })).not.toBeInTheDocument()
  })
})
