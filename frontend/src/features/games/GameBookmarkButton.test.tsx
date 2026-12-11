import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '../../test/mockFetch'
import { ApiError } from '../../shared/api'
import GameBookmarkButton from './GameBookmarkButton'

function deferredResponse() {
  let resolve!: (response: Response) => void
  const promise = new Promise<Response>(done => { resolve = done })
  return { promise, resolve }
}

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => vi.unstubAllGlobals())

describe('게임 즐겨찾기 버튼', () => {
  it('비회원에게 로그인 링크를 표시하고 저장 요청을 보내지 않는다', () => {
    render(<GameBookmarkButton gameId={7} bookmarked={false} onAuthFailure={vi.fn()} />)

    expect(screen.getByRole('link', { name: '로그인 후 게임 즐겨찾기' })).toHaveAttribute('href', '#/login')
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    expect(fetch).not.toHaveBeenCalled()
  })

  it.each([
    { status: 401, code: 'UNAUTHENTICATED', message: '다시 로그인해 주세요.' },
    { status: 403, code: 'ACCOUNT_SUSPENDED', message: '이용이 정지된 계정입니다.' },
  ])('$status 응답은 인증 오류 처리로 전달하고 저장 상태를 변경하지 않는다', async ({ status, code, message }) => {
    const failed = vi.fn()
    const changed = vi.fn()
    const suspension = { reason: '운영 정책 위반', suspendedAt: '2026-12-09T00:00:00Z' }
    vi.mocked(fetch).mockResolvedValueOnce(jsonResponse({ code, message, ...(status === 403 ? { suspension } : {}) }, status))
    render(<GameBookmarkButton gameId={7} bookmarked={false} token="member-token" onAuthFailure={failed} onChange={changed} />)

    await userEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))

    await waitFor(() => expect(failed).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ status, code, message })))
    expect(failed.mock.calls[0][0]).toBeInstanceOf(ApiError)
    if (status === 403) expect(failed.mock.calls[0][0].suspension).toEqual(suspension)
    expect(changed).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: '게임 즐겨찾기' })).toHaveAttribute('aria-pressed', 'false')
  })

  it('저장 실패를 안내하고 같은 작업을 재시도할 수 있다', async () => {
    const failed = vi.fn()
    vi.mocked(fetch).mockRejectedValueOnce(new TypeError('연결 실패'))
      .mockResolvedValueOnce(jsonResponse({ gameId: 7, bookmarked: true }))
    render(<GameBookmarkButton gameId={7} bookmarked={false} token="member-token" onAuthFailure={failed} />)

    await userEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('서버에 연결할 수 없습니다')
    expect(screen.getByRole('button', { name: '게임 즐겨찾기' })).toHaveAttribute('aria-pressed', 'false')
    await userEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    expect(await screen.findByRole('button', { name: '게임 즐겨찾기 해제' })).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(failed).not.toHaveBeenCalled()
  })

  it('토큰이 바뀐 뒤 이전 응답이 새 계정의 저장 요청 상태를 덮어쓰지 않는다', async () => {
    const oldRequest = deferredResponse()
    const currentRequest = deferredResponse()
    vi.mocked(fetch).mockReturnValueOnce(oldRequest.promise).mockReturnValueOnce(currentRequest.promise)
    const changed = vi.fn()
    const failed = vi.fn()
    const view = render(<GameBookmarkButton gameId={7} bookmarked={false} token="old-token" onAuthFailure={failed} onChange={changed} />)
    fireEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    const oldSignal = vi.mocked(fetch).mock.calls[0][1]?.signal
    view.rerender(<GameBookmarkButton gameId={7} bookmarked={false} token="new-token" onAuthFailure={failed} onChange={changed} />)
    expect(oldSignal?.aborted).toBe(true)
    fireEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    expect(fetch).toHaveBeenNthCalledWith(2, '/api/games/7/bookmark', expect.objectContaining({
      method: 'PUT', headers: { Authorization: 'Bearer new-token' },
    }))
    await act(async () => oldRequest.resolve(jsonResponse({ gameId: 7, bookmarked: true })))

    expect(changed).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: '저장 중…' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '저장 중…' })).toHaveAttribute('aria-pressed', 'false')
    expect(vi.mocked(fetch).mock.calls[1][1]?.signal?.aborted).toBe(false)
    await act(async () => currentRequest.resolve(jsonResponse({ gameId: 7, bookmarked: true })))
    expect(changed).toHaveBeenCalledExactlyOnceWith(true)
    expect(screen.getByRole('button', { name: '게임 즐겨찾기 해제' })).toBeEnabled()
    expect(failed).not.toHaveBeenCalled()
  })

  it('계정을 바꾼 뒤 도착한 이전 계정의 인증 오류를 무시한다', async () => {
    const oldRequest = deferredResponse()
    vi.mocked(fetch).mockReturnValueOnce(oldRequest.promise)
    const failed = vi.fn()
    const changed = vi.fn()
    const view = render(<GameBookmarkButton gameId={7} bookmarked={false} token="old-token" onAuthFailure={failed} onChange={changed} />)
    fireEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))

    view.rerender(<GameBookmarkButton gameId={7} bookmarked={true} token="new-token" onAuthFailure={failed} onChange={changed} />)
    await act(async () => oldRequest.resolve(jsonResponse({ code: 'UNAUTHENTICATED', message: '이전 계정 인증 만료' }, 401)))

    expect(screen.getByRole('button', { name: '게임 즐겨찾기 해제' })).toHaveAttribute('aria-pressed', 'true')
    expect(failed).not.toHaveBeenCalled()
    expect(changed).not.toHaveBeenCalled()
  })

  it.each([200, 401, 403])('화면을 벗어난 뒤 도착한 %s 응답과 콜백을 무시한다', async status => {
    const delayed = deferredResponse()
    vi.mocked(fetch).mockReturnValueOnce(delayed.promise)
    const failed = vi.fn()
    const changed = vi.fn()
    const view = render(<GameBookmarkButton gameId={7} bookmarked={false} token="member-token" onAuthFailure={failed} onChange={changed} />)
    fireEvent.click(screen.getByRole('button', { name: '게임 즐겨찾기' }))
    const signal = vi.mocked(fetch).mock.calls[0][1]?.signal

    view.unmount()
    expect(signal?.aborted).toBe(true)
    await act(async () => delayed.resolve(status === 200 ? jsonResponse({ gameId: 7, bookmarked: true })
      : jsonResponse({ code: status === 403 ? 'ACCOUNT_SUSPENDED' : 'UNAUTHENTICATED', message: '이전 화면 인증 오류' }, status)))

    expect(changed).not.toHaveBeenCalled()
    expect(failed).not.toHaveBeenCalled()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
