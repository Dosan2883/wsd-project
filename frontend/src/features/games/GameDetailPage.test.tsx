import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '../../test/mockFetch'
import App from '../../App'
import ArticleBrowser from '../articles/ArticleBrowser'
import GameDetailPage from './GameDetailPage'
import type { GameDetail } from './GameDetailPage'
import { trustedThumbnail } from '../../shared/articles'
import { rememberSession } from '../../shared/session'

const game = { id: 1, name: 'Dota 2', steamAppId: 570 }
const news = { id: 7, title: '새로운 패치', excerpt: '업데이트 안내', game, source: { code: 'steam', name: 'Steam' }, publishedAt: '2026-12-05T00:00:00Z' }
const detail: GameDetail = {
  ...game, igdbId: 2963, summary: '게임 소개\n<script>실행하지 않음</script>', releaseDate: '2013-07-09',
  coverUrl: 'https://images.igdb.com/igdb/image/upload/t_cover_big/co123.jpg',
  genres: ['전략'], platforms: ['PC'], officialUrl: 'https://www.dota2.com/', syncStatus: 'SYNCED', metadataSource: 'IGDB', syncedAt: '2026-12-05T00:00:00Z',
  developers: [{ name: 'Valve', websiteUrl: 'https://www.valvesoftware.com/' }],
  publishers: [{ name: 'Valve', websiteUrl: null }], supporting: [], latestNews: [news],
  bookmarked: false,
  price: { enabled: false, gameId: 1, country: 'KR', status: 'UNMAPPED', currentPrice: null, regularPrice: null,
    currency: null, discountPercent: null, shopName: null, dealUrl: null, fetchedAt: null, stale: false },
}
beforeEach(() => {
  sessionStorage.clear()
  window.history.replaceState(null, '', '/#/games/1')
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL) => String(input).endsWith('/prices')
    ? jsonResponse({ enabled: false, gameId: 1, country: 'KR', status: 'UNMAPPED' }) : jsonResponse(detail)))
})
afterEach(() => vi.unstubAllGlobals())

describe('공개 게임 상세', () => {
  it('비회원이 게임 상세 주소를 열고 회사와 연결 뉴스를 조회한다', async () => {
    const view = render(<App />)
    expect(await screen.findByRole('heading', { name: 'Dota 2', level: 1 })).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/games/1?country=KR', expect.objectContaining({ method: 'GET', headers: {} }))
    expect(await screen.findByText('가격 정보 연동이 비활성화되어 있습니다.')).toBeInTheDocument()
    expect(fetch).not.toHaveBeenCalledWith('/api/games/1/prices', expect.anything())
    expect(screen.getByRole('heading', { name: '개발사' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '배급사' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Valve ↗' })).toHaveAttribute('rel', 'noopener noreferrer')
    expect(screen.getByRole('link', { name: '새로운 패치' })).toHaveAttribute('href', '#/articles/7?gameId=1')
    expect(screen.getByRole('link', { name: '이 게임의 전체 뉴스 보기 →' })).toHaveAttribute('href', '#/articles?gameId=1')
    expect(view.container.querySelector('.game-summary script')).toBeNull()
    expect(screen.getByText(/<script>실행하지 않음/)).toBeInTheDocument()
  })

  it('누락된 메타데이터와 미연결 상태를 오류 없이 안내한다', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse({ ...detail, igdbId: null, summary: null, releaseDate: null, coverUrl: null, genres: [], platforms: [], developers: [], publishers: [], latestNews: [], syncStatus: 'UNMAPPED', metadataSource: 'NONE', syncedAt: null }))
    render(<GameDetailPage />)
    expect(await screen.findByText('아직 상세 게임 정보가 연결되지 않았습니다.')).toBeInTheDocument()
    expect(screen.getAllByText('정보 없음')).toHaveLength(6)
    expect(screen.getByRole('img', { name: '게임 커버 이미지 없음' })).toBeInTheDocument()
    expect(screen.getByText('아직 이 게임의 공개 뉴스가 없습니다.')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('IGDB 미연동 상태에서도 Steam 상세 정보와 커버를 표시한다', async () => {
    const cover = 'https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/570/header.jpg'
    vi.mocked(fetch).mockResolvedValue(jsonResponse({
      ...detail, igdbId: null, syncStatus: 'PENDING', metadataSource: 'STEAM', coverUrl: cover,
      summary: 'Steam 한국어 소개', developers: [{ name: 'Steam 개발사', websiteUrl: null }],
    }))
    render(<GameDetailPage />)
    expect(await screen.findByText('Steam 한국어 소개')).toBeInTheDocument()
    expect(screen.getByRole('img', { name: 'Dota 2 커버' })).toHaveAttribute('src', cover)
    expect(screen.getByText('Steam 개발사')).toBeInTheDocument()
    expect(screen.queryByText('아직 상세 게임 정보가 연결되지 않았습니다.')).not.toBeInTheDocument()
  })

  it('위험한 외부 주소를 차단하고 커버 수신 실패를 대체한다', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse({ ...detail, officialUrl: 'javascript:alert(1)', developers: [{ name: '외부 회사', websiteUrl: 'https://id:password@example.com' }], publishers: [{ name: '배급 회사', websiteUrl: 'http://example.com' }] }))
    render(<GameDetailPage />)
    const image = await screen.findByRole('img', { name: 'Dota 2 커버' })
    fireEvent.error(image)
    expect(screen.getByRole('img', { name: '게임 커버 이미지 없음' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '공식 웹사이트 ↗' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /외부 회사|배급 회사/ })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Steam 스토어 ↗' })).toHaveAttribute('href', 'https://store.steampowered.com/app/570/')
    expect(trustedThumbnail('https://images.igdb.com.evil.example/co1.jpg')).toBeNull()
    expect(trustedThumbnail('http://images.igdb.com/co1.jpg')).toBeNull()
  })

  it('통신 장애 뒤 재시도하고 존재하지 않는 게임은 404 안내를 표시한다', async () => {
    vi.mocked(fetch).mockRejectedValueOnce(new TypeError('연결 실패')).mockResolvedValue(jsonResponse({ code: 'GAME_NOT_FOUND', message: '게임을 찾을 수 없습니다.' }, 404))
    render(<GameDetailPage />)
    expect(await screen.findByRole('alert')).toHaveTextContent('서버에 연결할 수 없습니다')
    await userEvent.click(screen.getByRole('button', { name: '다시 시도' }))
    expect(await screen.findByRole('heading', { name: '게임을 찾을 수 없습니다' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeInTheDocument()
  })

  it('게임 이동 뒤 도착한 이전 응답을 화면에 반영하지 않는다', async () => {
    let finish!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { finish = resolve })).mockResolvedValue(jsonResponse({ ...detail, id: 2, name: '다른 게임' }))
    render(<GameDetailPage />)
    await act(async () => { window.location.hash = '/games/2'; window.dispatchEvent(new HashChangeEvent('hashchange')) })
    expect(await screen.findByRole('heading', { name: '다른 게임', level: 1 })).toBeInTheDocument()
    await act(async () => finish(jsonResponse(detail)))
    expect(screen.queryByRole('heading', { name: 'Dota 2', level: 1 })).not.toBeInTheDocument()
    expect(vi.mocked(fetch).mock.calls[0][1]?.signal?.aborted).toBe(true)
  })

  it('저장된 인증이 만료되어도 공개 게임 상세 주소를 보존한다', async () => {
    rememberSession({ accessToken: 'expired-token', expiresAt: new Date(Date.now() + 60000).toISOString() })
    vi.mocked(fetch).mockImplementation(async input => String(input) === '/api/me' ? jsonResponse({ code: 'UNAUTHENTICATED', message: '다시 로그인해 주세요.' }, 401) : jsonResponse(detail))
    render(<App />)
    expect(await screen.findByRole('heading', { name: 'Dota 2', level: 1 })).toBeInTheDocument()
    expect(window.location.hash).toBe('#/games/1')
    expect(fetch).toHaveBeenCalledWith('/api/games/1?country=KR', expect.objectContaining({ headers: {} }))
  })

  it('기사의 게임 배지와 선택한 게임 필터에서 상세 페이지로 진입한다', async () => {
    window.history.replaceState(null, '', '/#/articles?gameId=1')
    vi.mocked(fetch).mockImplementation(async input => String(input) === '/api/games' ? jsonResponse([game]) : jsonResponse({ items: [news, { ...news, id: 8, title: '미분류 글', game: null }], page: 0, size: 10, totalElements: 2, totalPages: 1 }))
    render(<ArticleBrowser onSessionExpired={vi.fn()} />)
    await waitFor(() => expect(screen.getByRole('link', { name: 'Dota 2' })).toHaveAttribute('href', '#/games/1'))
    expect(screen.getByRole('link', { name: '선택한 게임 상세 보기 →' })).toHaveAttribute('href', '#/games/1')
    expect(screen.queryByRole('link', { name: '미분류' })).not.toBeInTheDocument()
  })
})
