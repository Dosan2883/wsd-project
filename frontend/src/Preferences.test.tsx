import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { jsonResponse } from './test/mockFetch'
import App from './App'
import PriceSyncPanel from './features/admin/PriceSyncPanel'
import { LocaleProvider } from './shared/i18n/LocaleContext'
import { RegionProvider } from './shared/contexts/RegionContext'

const regions = {
  enabled: true, defaultCountry: 'JP',
  countries: [{ code: 'JP', currency: 'JPY' }, { code: 'CA', currency: 'CAD' }],
}
const emptyPage = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }
function renderApp() {
  return render(<LocaleProvider><RegionProvider><App /></RegionProvider></LocaleProvider>)
}

beforeEach(() => {
  window.history.replaceState(null, '', '/#/login')
  sessionStorage.clear()
  vi.spyOn(navigator, 'language', 'get').mockReturnValue('en-GB')
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  sessionStorage.clear()
})

describe('언어 및 구매 지역', () => {
  it('브라우저 언어로 시작하고 기존 오류와 페이지 제목을 즉시 전환하며 탭 설정을 복원한다', async () => {
    vi.stubGlobal('fetch', vi.fn(async (url: string) => url === '/api/prices/countries' ? jsonResponse(regions)
      : jsonResponse({ code: 'INVALID_CREDENTIALS', message: '이메일 또는 비밀번호가 올바르지 않습니다.' }, 401)))
    const view = renderApp()
    expect(await screen.findByRole('combobox', { name: 'Display language' })).toHaveValue('en')
    expect(document.documentElement.lang).toBe('en')
    expect(document.title).toBe('GAMELOG · Game news and community')
    const user = userEvent.setup()
    await user.type(screen.getByRole('textbox', { name: 'Email' }), 'member@example.com')
    await user.type(screen.getByLabelText('Password'), 'password-123')
    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is incorrect.')

    await user.selectOptions(screen.getByRole('combobox', { name: 'Display language' }), 'ko')
    expect(screen.getByRole('alert')).toHaveTextContent('이메일 또는 비밀번호가 올바르지 않습니다.')
    expect(document.documentElement.lang).toBe('ko')
    expect(document.title).toBe('GAMELOG · 게임 소식과 커뮤니티')
    expect(sessionStorage.getItem('gamelog.locale')).toBe('ko')
    expect(vi.mocked(fetch).mock.calls.filter(([url]) => url === '/api/auth/login')).toHaveLength(1)

    view.unmount()
    renderApp()
    expect(screen.getByRole('combobox', { name: '표시 언어' })).toHaveValue('ko')
    expect(await screen.findByRole('combobox', { name: '구매 지역' })).toHaveValue('JP')
  })

  it('지원 국가만 표시하고 URL 우선 지역을 게임 목록과 상세 조회에 사용한다', async () => {
    window.history.replaceState(null, '', '/#/games?country=ca')
    sessionStorage.setItem('gamelog.country', 'JP')
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (url === '/api/prices/countries') return jsonResponse(regions)
      if (url.startsWith('/api/games/catalog?')) return jsonResponse(emptyPage)
      if (url === '/api/games/7?country=JP') return jsonResponse({
        id: 7, name: 'Fixture Game', steamAppId: 7, summary: '게임 소개 원문', releaseDate: '2026-12-09',
        genres: ['Action'], platforms: ['PC'], developers: [], publishers: [], supporting: [], latestNews: [],
        metadataSource: 'IGDB', syncStatus: 'SYNCED', bookmarked: false,
        price: { gameId: 7, country: 'JP', status: 'AVAILABLE', currentPrice: 1234, regularPrice: 1234, currency: 'JPY',
          discountPercent: 0, shopName: 'Steam', dealUrl: null, fetchedAt: '2026-12-09T12:00:00Z', stale: false, enabled: true },
      })
      throw new Error(`예상하지 않은 요청 ${url}`)
    }))
    const view = renderApp()
    const select = await screen.findByRole('combobox', { name: 'Purchase region' })
    expect(select).toHaveValue('CA')
    expect(screen.queryByRole('option', { name: /South Korea/ })).not.toBeInTheDocument()
    expect(await screen.findByText('Prices for Canada (CA)')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith(expect.stringContaining('/api/games/catalog?page=0&size=20&country=CA'), expect.anything())

    await userEvent.selectOptions(select, 'JP')
    expect(window.location.hash).toBe('#/games?country=JP')
    expect(await screen.findByText('Prices for Japan (JP)')).toBeInTheDocument()
    expect(sessionStorage.getItem('gamelog.country')).toBe('JP')

    view.unmount()
    window.history.replaceState(null, '', '/#/games/7')
    renderApp()
    expect(await screen.findByText('¥1,234')).toBeInTheDocument()
    expect(screen.getByText('게임 소개 원문')).toBeInTheDocument()
    expect(screen.getByText('Dec 9, 2026')).toBeInTheDocument()
    expect(screen.getByText(/12:00 PM \(UTC\)/)).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/games/7?country=JP', expect.anything())
    expect(vi.mocked(fetch).mock.calls.some(([url]) => String(url).includes('/games/7/prices'))).toBe(false)
  })

  it('관리자가 선택한 동기화 지역을 요청에 보내고 구매 지역과 별도로 유지한다', async () => {
    vi.stubGlobal('fetch', vi.fn(async (url: string) => url === '/api/prices/countries' ? jsonResponse(regions)
      : jsonResponse({ total: 1, available: 1, noListing: 0, unmapped: 0, failed: 0 })))
    render(<LocaleProvider><RegionProvider><PriceSyncPanel token="admin-token" onAuthFailure={vi.fn()} /></RegionProvider></LocaleProvider>)
    const select = await screen.findByRole('combobox', { name: 'Region to sync' })
    expect(select).toHaveValue('JP')
    await userEvent.selectOptions(select, 'CA')
    await userEvent.click(screen.getByRole('button', { name: 'Sync all game prices' }))
    expect(await screen.findByRole('status')).toHaveTextContent('Canada (CA)')
    expect(fetch).toHaveBeenCalledWith('/api/admin/prices/sync?country=CA', expect.objectContaining({ method: 'POST' }))
    await waitFor(() => expect(sessionStorage.getItem('gamelog.country')).toBe('JP'))
  })
})
