import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '../../test/mockFetch'
import App from '../../App'
import ArticleBrowser from '../articles/ArticleBrowser'
import ArticleReactions from '../articles/ArticleReactions'
import BookmarkList from './BookmarkList'
import GameBookmarkButton from './GameBookmarkButton'
import GameCatalogPage from './GameCatalogPage'
import GameDetailPage from './GameDetailPage'
import type { GamePrice } from './GamePriceCard'

const price: GamePrice = { gameId: 3, country: 'KR', status: 'AVAILABLE', enabled: true, currentPrice: 15000,
  regularPrice: 30000, currency: 'KRW', discountPercent: 50, shopName: 'Steam', dealUrl: 'https://store.steampowered.com/app/570/',
  fetchedAt: '2026-12-09T00:00:00Z', stale: false }
const game = { id: 3, gameId: 3, name: '관심 전략 게임', steamAppId: 570, coverUrl: null, genres: ['전략'],
  releaseDate: '2013-07-09', publishedArticleCount: 2, price, bookmarked: true, bookmarkedAt: '2026-12-09T00:00:00Z' }
const page = { items: [game], page: 0, size: 20, totalElements: 1, totalPages: 1 }
const emptyArticles = { items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }
const authFailure = vi.fn()
beforeEach(() => {
  sessionStorage.clear()
  authFailure.mockReset()
  window.history.replaceState(null, '', '/#/games')
  vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(page)))
})
afterEach(() => vi.unstubAllGlobals())

describe('게임 즐겨찾기 화면', () => {
  it('게임 즐겨찾기를 추가하고 해제할 때 게임 API와 현재 토큰을 사용한다', async () => {
    vi.mocked(fetch).mockImplementation(async (_input, options) => jsonResponse({ gameId: 3, bookmarked: options?.method === 'PUT' }))
    render(<GameBookmarkButton gameId={3} bookmarked={false} token="member-token" onAuthFailure={authFailure} />)
    const actor = userEvent.setup()
    await actor.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    expect(await screen.findByRole('button', { name: '게임 즐겨찾기 해제' })).toHaveAttribute('aria-pressed', 'true')
    expect(fetch).toHaveBeenCalledWith('/api/games/3/bookmark', expect.objectContaining({ method: 'PUT', headers: { Authorization: 'Bearer member-token' } }))
    await actor.click(screen.getByRole('button', { name: '게임 즐겨찾기 해제' }))
    expect(await screen.findByRole('button', { name: '게임 즐겨찾기' })).toHaveAttribute('aria-pressed', 'false')
    expect(fetch).toHaveBeenLastCalledWith('/api/games/3/bookmark', expect.objectContaining({ method: 'DELETE' }))
  })

  it('저장 중 중복 클릭을 막고 정지 계정 응답을 전달한다', async () => {
    let finish!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    render(<GameBookmarkButton gameId={3} bookmarked={false} token="member-token" onAuthFailure={authFailure} />)
    const actor = userEvent.setup()
    await actor.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    expect(screen.getByRole('button', { name: '저장 중…' })).toBeDisabled()
    await actor.click(screen.getByRole('button', { name: '저장 중…' }))
    expect(fetch).toHaveBeenCalledTimes(1)
    await act(async () => finish(jsonResponse({ code: 'ACCOUNT_SUSPENDED', message: '정지된 계정입니다.' }, 403)))
    expect(authFailure).toHaveBeenCalledWith(expect.objectContaining({ code: 'ACCOUNT_SUSPENDED' }))
  })

  it('게임이 바뀐 뒤 이전 즐겨찾기 응답을 반영하지 않는다', async () => {
    let finish!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const view = render(<GameBookmarkButton gameId={3} bookmarked={false} token="member-token" onAuthFailure={authFailure} />)
    await userEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    view.rerender(<GameBookmarkButton gameId={4} bookmarked={false} token="member-token" onAuthFailure={authFailure} />)
    await act(async () => finish(jsonResponse({ gameId: 3, bookmarked: true })))
    expect(screen.getByRole('button', { name: '게임 즐겨찾기' })).toHaveAttribute('aria-pressed', 'false')
    expect(vi.mocked(fetch).mock.calls[0][1]?.signal?.aborted).toBe(true)
  })

  it('마이페이지에서 게임·가격·뉴스 링크를 표시하고 마지막 항목을 해제한다', async () => {
    vi.mocked(fetch).mockImplementation(async (_input, options) => options?.method === 'DELETE'
      ? jsonResponse({ gameId: 3, bookmarked: false }) : jsonResponse(page))
    render(<BookmarkList token="member-token" onAuthFailure={authFailure} />)
    expect(await screen.findByRole('link', { name: game.name })).toHaveAttribute('href', '#/games/3')
    expect(screen.getByText(/15,000/)).toBeInTheDocument()
    expect(screen.getByText('-50%')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '최신 뉴스 보기 (2) →' })).toHaveAttribute('href', '#/articles?gameId=3')
    expect(screen.getByRole('link', { name: '관심 게임 뉴스 보기 →' })).toHaveAttribute('href', '#/articles?onlyBookmarkedGames=true')
    vi.mocked(fetch).mockImplementation(async (_input, options) => options?.method === 'DELETE'
      ? jsonResponse({ gameId: 3, bookmarked: false }) : jsonResponse({ ...page, items: [], totalElements: 0, totalPages: 0 }))
    await userEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기 해제' }))
    expect(await screen.findByText('즐겨찾기한 게임이 없습니다.')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/me/bookmarks?page=0&size=20&country=KR', expect.objectContaining({ headers: { Authorization: 'Bearer member-token' } }))
    expect(fetch).toHaveBeenCalledWith('/api/games/3/bookmark', expect.objectContaining({ method: 'DELETE' }))
  })

  it('게임 허브에서 회원의 즐겨찾기 상태를 표시한다', async () => {
    render(<GameCatalogPage token="member-token" onAuthFailure={authFailure} />)
    expect(await screen.findByRole('link', { name: game.name })).toHaveAttribute('href', '#/games/3')
    expect(screen.getByRole('button', { name: '게임 즐겨찾기 해제' })).toHaveAttribute('aria-pressed', 'true')
    expect(fetch).toHaveBeenCalledWith('/api/games/catalog?page=0&size=20&country=KR&q=', expect.objectContaining({ headers: { Authorization: 'Bearer member-token' } }))
  })

  it('게임 허브 주소가 상세 화면으로 분기되지 않고 비회원에게 로그인 링크를 제공한다', async () => {
    render(<App />)
    expect(await screen.findByRole('heading', { name: '관심 게임을 찾아보세요' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '로그인 후 게임 즐겨찾기' })).toHaveAttribute('href', '#/login')
    expect(screen.queryByRole('button', { name: '게임 즐겨찾기' })).not.toBeInTheDocument()
  })

  it('게임 상세 요청에 토큰을 전달하고 통합 가격과 즐겨찾기를 표시한다', async () => {
    window.history.replaceState(null, '', '/#/games/3')
    vi.mocked(fetch).mockResolvedValue(jsonResponse({ ...game, igdbId: null, summary: null, platforms: [], officialUrl: null,
      syncStatus: 'PENDING', metadataSource: 'NONE', syncedAt: null, developers: [], publishers: [], supporting: [], latestNews: [] }))
    render(<GameDetailPage token="member-token" onAuthFailure={authFailure} />)
    expect(await screen.findByRole('heading', { name: game.name, level: 1 })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '게임 즐겨찾기 해제' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByText(/15,000/)).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(fetch).toHaveBeenCalledWith('/api/games/3?country=KR', expect.objectContaining({ headers: { Authorization: 'Bearer member-token' } }))
  })

  it('뉴스 반응에는 좋아요만 표시한다', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse({ likeCount: 2, liked: false }))
    render(<ArticleReactions articleId={8} token="member-token" onAuthFailure={authFailure} />)
    await userEvent.click(await screen.findByRole('button', { name: '좋아요 2' }))
    expect(fetch).toHaveBeenCalledWith('/api/articles/8/like', expect.objectContaining({ method: 'PUT' }))
    expect(screen.queryByRole('button', { name: /즐겨찾기/ })).not.toBeInTheDocument()
  })

  it('관심 게임 뉴스 필터를 인증과 함께 전달하고 게임 변경·상세 복귀에서도 유지한다', async () => {
    window.history.replaceState(null, '', '/#/articles?page=2&q=패치&onlyBookmarkedGames=true')
    const article = { id: 8, title: '관심 게임 패치', excerpt: '패치 안내', game: { id: 3, name: game.name, steamAppId: 570 },
      source: { code: 'steam', name: 'Steam' }, publishedAt: '2026-12-09T00:00:00Z' }
    vi.mocked(fetch).mockImplementation(async input => {
      const path = String(input)
      if (path === '/api/games') return jsonResponse([{ id: 3, name: game.name, steamAppId: 570 }])
      if (path === '/api/articles/8') return jsonResponse({ ...article, body: '공개 본문', originalUrl: '', createdAt: article.publishedAt })
      if (path.endsWith('/reactions')) return jsonResponse({ likeCount: 0, liked: false })
      if (path.includes('/comments')) return jsonResponse(emptyArticles)
      return jsonResponse({ ...emptyArticles, items: [article], totalElements: 1, totalPages: 1 })
    })
    render(<ArticleBrowser token="member-token" onSessionExpired={authFailure} />)
    expect(await screen.findByRole('checkbox', { name: '관심 게임 뉴스만 보기' })).toBeChecked()
    expect(fetch).toHaveBeenCalledWith(expect.stringContaining('onlyBookmarkedGames=true'), expect.objectContaining({ headers: { Authorization: 'Bearer member-token' } }))
    const actor = userEvent.setup()
    await actor.selectOptions(screen.getByLabelText('게임'), '3')
    await waitFor(() => expect(window.location.hash).toContain('gameId=3'))
    expect(window.location.hash).toContain('onlyBookmarkedGames=true')
    await actor.click(await screen.findByRole('link', { name: article.title }))
    await screen.findByText('공개 본문')
    expect(screen.getByRole('link', { name: '← 글 목록으로' })).toHaveAttribute('href', '#/articles?q=%ED%8C%A8%EC%B9%98&onlyBookmarkedGames=true&gameId=3')
  })

  it('비회원 관심 게임 주소는 로그인 안내를 표시하고 전체 뉴스를 대신 노출하지 않는다', async () => {
    window.history.replaceState(null, '', '/#/articles?onlyBookmarkedGames=true')
    vi.mocked(fetch).mockResolvedValue(jsonResponse([{ id: game.id, name: game.name, steamAppId: game.steamAppId }]))
    render(<ArticleBrowser onSessionExpired={authFailure} />)
    expect(await screen.findByRole('alert')).toHaveTextContent('관심 게임 뉴스를 보려면 로그인해 주세요.')
    expect(fetch).not.toHaveBeenCalledWith(expect.stringContaining('/api/articles'), expect.anything())
    expect(authFailure).not.toHaveBeenCalled()
    expect(screen.getByRole('link', { name: '로그인' })).toHaveAttribute('href', '#/login')
  })
})
