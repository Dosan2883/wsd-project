import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import PriceSyncPanel from './PriceSyncPanel'

const summary = { total: 5, available: 2, noListing: 1, unmapped: 1, failed: 1 }
const reply = (body: unknown, status = 200) => ({ ok: status === 200, status, json: async () => body }) as Response

beforeEach(() => vi.stubGlobal('fetch', vi.fn(async () => reply(summary))))
afterEach(() => vi.unstubAllGlobals())

describe('관리자 가격 동기화', () => {
  it('관리자 토큰으로 가격 동기화를 실행하고 결과를 표시한다', async () => {
    let complete!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
    render(<PriceSyncPanel token="admin-token" onAuthFailure={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: '전체 가격 정보 동기화' }))
    expect(screen.getByRole('button', { name: '가격 정보 동기화 중…' })).toBeDisabled()
    expect(fetch).toHaveBeenCalledWith('/api/admin/prices/sync', expect.objectContaining({ method: 'POST', headers: { Authorization: 'Bearer admin-token' } }))
    await act(async () => complete(reply(summary)))
    expect(await screen.findByRole('status')).toHaveTextContent('전체 5 · 가격 확인 2 · 판매 정보 없음 1 · 미연결 1 · 실패 1')
  })

  it('비활성 오류는 가격 영역에 표시한다', async () => {
    const denied = vi.fn()
    vi.mocked(fetch).mockResolvedValueOnce(reply({ code: 'ITAD_DISABLED', message: 'ITAD 가격 연동이 비활성화되어 있습니다.' }, 503))
    render(<PriceSyncPanel token="admin-token" onAuthFailure={denied} />)
    await userEvent.click(screen.getByRole('button', { name: '전체 가격 정보 동기화' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('ITAD 가격 연동이 비활성화되어 있습니다.')
    expect(denied).not.toHaveBeenCalled()
  })
})
