import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '../../test/mockFetch'
import App from '../../App'
import { rememberSession } from '../../shared/session'
import type { ReportDetail } from '../../shared/reports'

const createdAt = '2026-11-25T05:00:00Z'
const article = { id: 3, title: 'Steam 업데이트', excerpt: '신고 당시 발췌', gameId: 1, gameName: '기존 게임', status: 'PUBLISHED', version: 0 } as const
const detail: ReportDetail = {
  current: { ...article, gameId: 2, gameName: '현재 게임', version: 2 },
  reportCount: 3,
  report: { id: 9, reporterId: 7, targetType: 'ARTICLE', targetId: 3, reasonCode: 'WRONG_GAME', description: '게임을 확인해 주세요.',
    targetSnapshot: article, status: 'OPEN', version: 0, resolvedAt: null, resolutionNote: null, createdAt },
}
const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 })
const user = (role: 'USER' | 'ADMIN') => ({ id: 7, email: 'member@example.com', role, status: 'ACTIVE', createdAt })

beforeEach(() => {
  sessionStorage.clear()
  rememberSession({ accessToken: 'report-test-token', expiresAt: new Date(Date.now() + 60000).toISOString() })
})
afterEach(() => vi.unstubAllGlobals())

describe('뉴스 신고 화면', () => {
  it('뉴스 상세에서 신고하고 내 신고에서 접수 상태를 확인한다', async () => {
    window.history.replaceState(null, '', '/#/articles/3')
    vi.stubGlobal('fetch', vi.fn(async (path: string) => {
      if (path === '/api/me') return jsonResponse(user('USER'))
      if (path === '/api/articles/3') return jsonResponse({ id: 3, title: article.title, body: '뉴스 내용', game: null,
        source: { code: 'steam', name: 'Steam' }, publishedAt: createdAt, originalUrl: 'https://example.com/news/3', createdAt })
      if (path.startsWith('/api/articles/3/comments')) return jsonResponse(page([]))
      if (path === '/api/reports') return jsonResponse(detail.report, 201)
      if (path === '/api/me/reports?page=0') return jsonResponse(page([detail.report]))
      throw new Error(path)
    }))
    render(<App />)
    const actor = userEvent.setup()
    await actor.click(await screen.findByRole('button', { name: '뉴스 신고' }))
    await actor.selectOptions(screen.getByLabelText('신고 사유'), 'WRONG_GAME')
    await actor.type(screen.getByLabelText('상세 내용 (선택)'), '게임을 확인해 주세요.')
    await actor.click(screen.getByRole('button', { name: '신고 접수' }))
    expect(await screen.findByText('신고가 접수되었습니다.')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/reports', expect.objectContaining({ method: 'POST', body: JSON.stringify({
      targetType: 'ARTICLE', targetId: 3, reasonCode: 'WRONG_GAME', description: '게임을 확인해 주세요.',
    }) }))
    await actor.click(screen.getByRole('link', { name: '내 신고 확인' }))
    expect(await screen.findByText('접수')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '내 신고' })).toBeInTheDocument()
  })

  it('관리자는 누적 신고 수와 스냅샷을 확인하고 현재 버전으로 숨김을 저장한다', async () => {
    window.history.replaceState(null, '', '/#/reports')
    vi.stubGlobal('fetch', vi.fn(async (path: string) => {
      if (path === '/api/me') return jsonResponse(user('ADMIN'))
      if (path.startsWith('/api/admin/reports?')) return jsonResponse(page([{ report: detail.report, reportCount: 3 }]))
      if (path === '/api/admin/reports/9') return jsonResponse(detail)
      if (path === '/api/admin/reports/9/resolve') return jsonResponse({ ...detail,
        report: { ...detail.report, status: 'RESOLVED', resolutionNote: '정책에 따라 숨김' },
        current: { ...detail.current, status: 'HIDDEN' },
      })
      throw new Error(path)
    }))
    render(<App />)
    const actor = userEvent.setup()
    await actor.selectOptions(await screen.findByLabelText('정렬'), 'MOST_REPORTED')
    expect(await screen.findByText('신고 3건')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/admin/reports?sort=MOST_REPORTED&page=0&status=OPEN', expect.anything())
    await actor.click(screen.getByRole('button', { name: 'Steam 업데이트' }))
    const snapshot = (await screen.findByRole('heading', { name: '접수 당시 뉴스' })).closest('section')!
    const current = screen.getByRole('heading', { name: '현재 뉴스' }).closest('section')!
    expect(within(snapshot).getByText('기존 게임 · 공개')).toBeInTheDocument()
    expect(within(current).getByText('현재 게임 · 공개')).toBeInTheDocument()
    await actor.selectOptions(screen.getByLabelText('처리 방식'), 'HIDE_ARTICLE')
    await actor.type(screen.getByLabelText('처리 사유'), '정책에 따라 숨김')
    await actor.click(screen.getByRole('button', { name: '처리 저장' }))
    expect(await screen.findByText('신고 처리가 저장되었습니다.')).toBeInTheDocument()
    expect(screen.getByText('현재 게임 · 숨김')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/admin/reports/9/resolve', expect.objectContaining({ method: 'POST', body: JSON.stringify({
      reason: '정책에 따라 숨김', reportVersion: 0, articleVersion: 2, action: 'HIDE_ARTICLE',
    }) }))
  })

  it('관리자가 사용자 신고의 접수 당시 댓글을 보고 사용자 정지를 처리한다', async () => {
    window.history.replaceState(null, '', '/#/reports')
    const target = { id: 4, status: 'ACTIVE' as const, version: 1, suspensionReason: null, suspendedAt: null }
    const evidence = { id: 5, articleId: 3, userId: 4, status: 'ACTIVE' as const, body: '삭제 전 댓글 원문', version: 0 }
    const userDetail: ReportDetail = {
      current: target, reportCount: 1,
      report: { ...detail.report, targetType: 'USER', targetId: 4, reportedUserId: 4, evidenceCommentId: 5,
        reasonCode: 'SPAM', targetSnapshot: { user: target, evidence } },
    }
    vi.stubGlobal('fetch', vi.fn(async (path: string) => {
      if (path === '/api/me') return jsonResponse(user('ADMIN'))
      if (path.startsWith('/api/admin/reports?')) return jsonResponse(page([userDetail]))
      if (path === '/api/admin/reports/9') return jsonResponse(userDetail)
      if (path === '/api/admin/reports/9/resolve') return jsonResponse({ ...userDetail,
        report: { ...userDetail.report, status: 'RESOLVED' },
        current: { ...target, status: 'SUSPENDED', suspensionReason: '광고 반복 게시' },
      })
      throw new Error(path)
    }))
    render(<App />)
    const actor = userEvent.setup()
    await actor.click(await screen.findByRole('button', { name: '사용자 #4' }))
    expect(await screen.findByText('삭제 전 댓글 원문')).toBeInTheDocument()
    expect(screen.queryByRole('option', { name: '뉴스 숨김' })).not.toBeInTheDocument()
    await actor.selectOptions(screen.getByLabelText('처리 방식'), 'SUSPEND_USER')
    await actor.type(screen.getByLabelText('처리 사유'), '광고 반복 게시')
    await actor.click(screen.getByRole('button', { name: '처리 저장' }))
    expect(await screen.findByText('사용자 #4 · 정지')).toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/admin/reports/9/resolve', expect.objectContaining({ body: JSON.stringify({
      reason: '광고 반복 게시', reportVersion: 0, targetVersion: 1, action: 'SUSPEND_USER',
    }) }))
  })
})
