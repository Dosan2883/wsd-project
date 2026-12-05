import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import ArticleComments from './ArticleComments'

const createdAt = '2026-11-26T03:00:00Z'
const own = { id: 1, body: '내가 쓴 댓글', authorId: 7, mine: true, status: 'ACTIVE', version: 0, createdAt, updatedAt: createdAt }
const other = { ...own, id: 2, body: '다른 회원의 댓글', authorId: 8, mine: false }
const reply = (body: unknown, status = 200) => ({ ok: status >= 200 && status < 300, status, json: async () => body }) as Response

afterEach(() => vi.unstubAllGlobals())

it('본인 댓글만 수정·삭제 버튼이 있고 계정 신고에는 다른 작성자의 댓글 ID가 포함된다', async () => {
  let mine = own
  vi.stubGlobal('fetch', vi.fn(async (path: string, options: RequestInit) => {
    if (path === '/api/articles/3/comments?page=0') return reply({ items: [mine, other, { ...other, id: 3, body: '비공개 검사 문자열', status: 'HIDDEN' }],
      page: 0, size: 20, totalElements: 3, totalPages: 1 })
    if (path === '/api/comments/1' && options.method === 'PATCH') {
      mine = { ...own, body: '수정된 댓글', version: 1 }
      return reply(mine)
    }
    if (path === '/api/comments/1?version=1' && options.method === 'DELETE') {
      mine = { ...mine, status: 'DELETED' }
      return reply(null, 204)
    }
    if (path === '/api/reports') return reply({}, 201)
    throw new Error(path)
  }))
  render(<ArticleComments articleId={3} token="test-token" onAuthFailure={vi.fn()} />)
  const actor = userEvent.setup()
  const otherRow = (await screen.findByText('다른 회원의 댓글')).closest('li')!
  expect(within(otherRow).queryByRole('button', { name: '수정' })).not.toBeInTheDocument()
  expect(screen.getByText('관리자가 숨긴 댓글입니다.')).toBeInTheDocument()
  expect(screen.queryByText('비공개 검사 문자열')).not.toBeInTheDocument()
  await actor.click(screen.getByRole('button', { name: '사용자 신고' }))
  await actor.selectOptions(screen.getByLabelText('신고 사유'), 'SPAM')
  await actor.click(screen.getByRole('button', { name: '신고 접수' }))
  expect(await screen.findByText('신고가 접수되었습니다.')).toBeInTheDocument()
  expect(fetch).toHaveBeenCalledWith('/api/reports', expect.objectContaining({ body: JSON.stringify({
    targetType: 'USER', targetId: 8, reasonCode: 'SPAM', description: null, evidenceCommentId: 2,
  }) }))
  await actor.click(screen.getByRole('button', { name: '수정' }))
  const field = screen.getByLabelText('댓글 수정 내용')
  await actor.clear(field)
  await actor.type(field, '수정된 댓글')
  await actor.click(screen.getByRole('button', { name: '수정 저장' }))
  await screen.findByText('수정된 댓글', { selector: 'p' })
  await actor.click(screen.getByRole('button', { name: '삭제' }))
  await actor.click(screen.getByRole('button', { name: '삭제 확인' }))
  expect(await screen.findByText('삭제된 댓글입니다.')).toBeInTheDocument()
})
