import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { jsonResponse } from '../../test/mockFetch'
import App from '../../App'
import { rememberSession } from '../../shared/session'
import type { ManagedUser, ModerationAction } from '../../shared/reports'

const createdAt = '2026-12-05T03:00:00Z'
const administrator = { id: 7, email: 'admin@example.com', role: 'ADMIN', status: 'ACTIVE', createdAt }
const member: ManagedUser = { id: 4, email: 'reader@example.com', role: 'USER', status: 'ACTIVE', version: 2, suspensionReason: null, suspendedAt: null }
const own: ManagedUser = { ...member, ...administrator, role: 'ADMIN', status: 'ACTIVE' }
const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 })
const hiddenArticle = { id: 3, title: '복구할 뉴스', excerpt: '발췌', gameId: null, gameName: null, status: 'HIDDEN' as const, version: 1 }
const hideAction: ModerationAction = {
  id: 20, reportId: 9, previousActionId: null, actorId: 7, targetType: 'ARTICLE', targetId: 3, action: 'HIDE_ARTICLE', reason: '숨김 사유', createdAt,
  beforeState: { article: { ...hiddenArticle, status: 'PUBLISHED', version: 0 }, reportStatus: 'OPEN', reportVersion: 0 },
  afterState: { article: hiddenArticle, reportStatus: 'RESOLVED', reportVersion: 1 },
}

beforeEach(() => {
  sessionStorage.clear()
  rememberSession({ accessToken: 'admin-test-token', expiresAt: new Date(Date.now() + 60000).toISOString() })
})
afterEach(() => vi.unstubAllGlobals())

it('회원 관리에서 본인 정지를 숨기고 검색한 회원을 정지·해제한다', async () => {
  window.history.replaceState(null, '', '/#/users')
  let current = member
  vi.stubGlobal('fetch', vi.fn(async (path: string) => {
    if (path === '/api/me') return jsonResponse(administrator)
    if (path.startsWith('/api/admin/users?')) return jsonResponse(page([own, current]))
    if (path === '/api/admin/users/4/suspend') {
      current = { ...member, status: 'SUSPENDED', version: 3, suspensionReason: '광고 반복', suspendedAt: createdAt }
      return jsonResponse({ targetType: 'USER', targetId: 4, version: 3, status: 'SUSPENDED', actionId: 30 })
    }
    if (path === '/api/admin/users/4/restore') {
      current = { ...member, version: 4 }
      return jsonResponse({ targetType: 'USER', targetId: 4, version: 4, status: 'ACTIVE', actionId: 31 })
    }
    throw new Error(path)
  }))
  render(<App />)
  const actor = userEvent.setup()
  const ownRow = (await screen.findByRole('heading', { name: own.email })).closest('li')!
  expect(within(ownRow).queryByRole('button', { name: '회원 정지' })).not.toBeInTheDocument()
  await actor.type(screen.getByLabelText('이메일 검색'), 'reader')
  await actor.click(screen.getByRole('button', { name: '회원 검색' }))
  await screen.findByRole('button', { name: '회원 정지' })
  expect(fetch).toHaveBeenCalledWith('/api/admin/users?page=0&size=20&q=reader', expect.anything())
  await actor.click(screen.getByRole('button', { name: '회원 정지' }))
  await actor.type(screen.getByLabelText('회원 정지 사유'), '광고 반복')
  await actor.click(screen.getByRole('button', { name: '회원 정지 저장' }))
  expect(await screen.findByText('회원이 정지되었습니다.')).toBeInTheDocument()
  expect(fetch).toHaveBeenCalledWith('/api/admin/users/4/suspend', expect.objectContaining({ body: JSON.stringify({ reason: '광고 반복', version: 2 }) }))
  await actor.click(await screen.findByRole('button', { name: '정지 해제' }))
  await actor.type(screen.getByLabelText('정지 해제 사유'), '오조치 확인')
  await actor.click(screen.getByRole('button', { name: '정지 해제 저장' }))
  expect(await screen.findByText('회원 정지가 해제되었습니다.')).toBeInTheDocument()
  expect(fetch).toHaveBeenCalledWith('/api/admin/users/4/restore', expect.objectContaining({ body: JSON.stringify({ reason: '오조치 확인', version: 3 }) }))
})

it('처리 이력의 뉴스 복구가 기존 조치와 버전을 참조하고 이전 신고 상태를 유지한다', async () => {
  window.history.replaceState(null, '', '/#/moderation-actions')
  let restored = false
  const restoration: ModerationAction = { ...hideAction, id: 21, reportId: null, previousActionId: 20, action: 'RESTORE_ARTICLE', reason: '숨김 오류 확인',
    beforeState: { article: hiddenArticle, reportStatus: null, reportVersion: null },
    afterState: { article: { ...hiddenArticle, status: 'PUBLISHED', version: 2 }, reportStatus: null, reportVersion: null },
  }
  vi.stubGlobal('fetch', vi.fn(async (path: string) => {
    if (path === '/api/me') return jsonResponse(administrator)
    if (path === '/api/admin/moderation-actions?page=0') return jsonResponse(page(restored ? [restoration, hideAction] : [hideAction]))
    if (path === '/api/admin/articles/3/restore') {
      restored = true
      return jsonResponse({ targetType: 'ARTICLE', targetId: 3, version: 2, status: 'PUBLISHED', actionId: 21 })
    }
    throw new Error(path)
  }))
  render(<App />)
  const actor = userEvent.setup()
  await actor.click(await screen.findByRole('button', { name: '뉴스 복구' }))
  await actor.type(screen.getByLabelText('뉴스 복구 사유'), '숨김 오류 확인')
  await actor.click(screen.getByRole('button', { name: '뉴스 복구 저장' }))
  expect(await screen.findByText('복구가 저장되었습니다.')).toBeInTheDocument()
  expect(fetch).toHaveBeenCalledWith('/api/admin/articles/3/restore', expect.objectContaining({ body: JSON.stringify({ reason: '숨김 오류 확인', version: 1, previousActionId: 20 }) }))
  expect(await screen.findByText('이전 조치 #20 복구')).toBeInTheDocument()
  expect(screen.getByText('접수 → 처리 완료')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '뉴스 복구' })).not.toBeInTheDocument()
})

it('이전 버전의 댓글 복구가 충돌하면 다시 저장하지 않고 현재 상태를 새로 읽는다', async () => {
  window.history.replaceState(null, '', '/#/moderation-actions')
  const hidden = { id: 6, articleId: 3, userId: 4, body: '숨긴 본문', status: 'HIDDEN' as const, version: 2 }
  const entry: ModerationAction = { ...hideAction, id: 25, action: 'HIDE_COMMENT', targetType: 'COMMENT', targetId: 6,
    beforeState: { comment: { ...hidden, status: 'ACTIVE', version: 1 }, reportStatus: 'OPEN', reportVersion: 0 },
    afterState: { comment: hidden, reportStatus: 'RESOLVED', reportVersion: 1 },
  }
  vi.stubGlobal('fetch', vi.fn(async (path: string) => {
    if (path === '/api/me') return jsonResponse(administrator)
    if (path === '/api/admin/moderation-actions?page=0') return jsonResponse(page([entry]))
    if (path === '/api/admin/comments/6/restore') return jsonResponse({ code: 'STATE_CONFLICT', message: '댓글 상태가 변경되었습니다.' }, 409)
    throw new Error(path)
  }))
  render(<App />)
  const actor = userEvent.setup()
  await actor.click(await screen.findByRole('button', { name: '댓글 복구' }))
  await actor.type(screen.getByLabelText('댓글 복구 사유'), '댓글 숨김 검토')
  await actor.click(screen.getByRole('button', { name: '댓글 복구 저장' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('댓글 상태가 변경되었습니다.')
  expect(screen.getByRole('button', { name: '댓글 복구 저장' })).toBeDisabled()
  await actor.click(screen.getByRole('button', { name: '현재 상태 새로고침' }))
  expect(await screen.findByRole('button', { name: '댓글 복구' })).toBeInTheDocument()
  expect(vi.mocked(fetch).mock.calls.filter(([path]) => path === '/api/admin/moderation-actions?page=0')).toHaveLength(2)
})
