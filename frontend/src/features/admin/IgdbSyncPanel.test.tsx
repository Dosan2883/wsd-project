import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '../../test/mockFetch'
import IgdbSyncPanel from './IgdbSyncPanel'

const result = { total: 5, synced: 3, unmapped: 1, failed: 1, errors: [{ gameId: 2, message: 'IGDB 연결에 실패했습니다.' }] }
const denied = vi.fn()
beforeEach(() => { denied.mockReset(); vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(result))) })
afterEach(() => vi.unstubAllGlobals())

describe('관리자 IGDB 동기화', () => {
  it('중복 요청을 막고 관리자 토큰으로 동기화 결과를 표시한다', async () => {
    let finish!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    render(<IgdbSyncPanel token="admin-token" onAuthFailure={denied} />)
    await userEvent.click(screen.getByRole('button', { name: '전체 게임 정보 동기화' }))
    const pending = screen.getByRole('button', { name: '게임 정보 동기화 중…' })
    expect(pending).toBeDisabled(); fireEvent.click(pending)
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(fetch).toHaveBeenCalledWith('/api/admin/games/sync-igdb', expect.objectContaining({ method: 'POST', headers: { Authorization: 'Bearer admin-token' } }))
    await act(async () => finish(jsonResponse(result)))
    expect(await screen.findByRole('status')).toHaveTextContent(/전체\s*5.*성공\s*3.*미매핑\s*1.*실패\s*1/)
    expect(screen.getByRole('link', { name: '게임 #2' })).toHaveAttribute('href', '#/games/2')
  })

  it('비활성화 응답은 동기화 영역에 안내하고 다시 시도할 수 있다', async () => {
    vi.mocked(fetch).mockResolvedValueOnce(jsonResponse({ code: 'IGDB_DISABLED', message: 'IGDB 연동이 비활성화되어 있습니다.' }, 503))
    render(<IgdbSyncPanel token="admin-token" onAuthFailure={denied} />)
    await userEvent.click(screen.getByRole('button', { name: '전체 게임 정보 동기화' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('IGDB 연동이 비활성화되어 있습니다.')
    expect(screen.getByRole('button', { name: '전체 게임 정보 동기화' })).toBeEnabled()
    expect(denied).not.toHaveBeenCalled()
  })

  it('정지와 만료는 공통 인증 처리에 전달한다', async () => {
    vi.mocked(fetch).mockResolvedValueOnce(jsonResponse({ code: 'ACCOUNT_SUSPENDED', message: '정지된 계정입니다.' }, 403))
    render(<IgdbSyncPanel token="admin-token" onAuthFailure={denied} />)
    await userEvent.click(screen.getByRole('button', { name: '전체 게임 정보 동기화' }))
    await waitFor(() => expect(denied).toHaveBeenCalledWith(expect.objectContaining({ code: 'ACCOUNT_SUSPENDED' })))
  })

  it('화면을 나간 뒤 도착한 동기화 응답을 무시한다', async () => {
    let finish!: (response: Response) => void
    vi.mocked(fetch).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const view = render(<IgdbSyncPanel token="admin-token" onAuthFailure={denied} />)
    await userEvent.click(screen.getByRole('button', { name: '전체 게임 정보 동기화' }))
    view.unmount()
    await act(async () => finish(jsonResponse(result)))
    expect(vi.mocked(fetch).mock.calls[0][1]?.signal?.aborted).toBe(true)
    expect(denied).not.toHaveBeenCalled()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
  })
})
