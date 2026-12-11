import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ArticleArchiveControls from './ArticleArchiveControls'

const response = (body: unknown, status = 200) => ({
  ok: status >= 200 && status < 300,
  status,
  headers: new Headers({ 'content-type': 'application/json' }),
  json: async () => body,
}) as Response

function controls(gameId: number, onLoaded = vi.fn(), onAuthFailure = vi.fn(), exhausted = false) {
  return <ArticleArchiveControls key={gameId} gameId={gameId} canLoad token="test-token" exhausted={exhausted}
    onLoaded={onLoaded} onAuthFailure={onAuthFailure} />
}

afterEach(() => vi.unstubAllGlobals())

describe('과거 뉴스 아카이브 조작', () => {
  it('로그인 전에는 로그인 링크를 보이고 요청하지 않는다', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
    render(<ArticleArchiveControls gameId={7} canLoad exhausted={false} onLoaded={vi.fn()} onAuthFailure={vi.fn()} />)

    expect(screen.getByRole('link', { name: '로그인하면 더 이전 Steam 공지를 불러올 수 있습니다.' })).toHaveAttribute('href', '#/login')
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('추가된 기사가 있을 때 전체 개수를 알리고, 빈 결과는 안내한다', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ savedCount: 3, exhausted: false, totalPublishedCount: 23 }))
      .mockResolvedValueOnce(response({ savedCount: 0, exhausted: false, totalPublishedCount: 23 }))
    vi.stubGlobal('fetch', fetchMock)
    const onLoaded = vi.fn()
    const actor = userEvent.setup()
    const { rerender } = render(controls(7, onLoaded))

    await actor.click(screen.getByRole('button', { name: '더 이전 뉴스 불러오기' }))
    expect(await screen.findByRole('button', { name: '더 이전 뉴스 불러오기' })).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledWith('/api/games/7/news/archive', expect.objectContaining({ method: 'POST' }))
    expect(onLoaded).toHaveBeenCalledWith(23)

    rerender(controls(7, onLoaded))
    await actor.click(screen.getByRole('button', { name: '더 이전 뉴스 불러오기' }))
    expect(await screen.findByRole('status')).toHaveTextContent('이 구간에 새로 공개된 공지가 없습니다.')
    expect(onLoaded).toHaveBeenCalledTimes(1)
  })

  it('소진 응답을 완료 상태로 표시하고 인증 실패를 부모에 전달한다', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response({ savedCount: 0, exhausted: true, totalPublishedCount: 4 }))
      .mockResolvedValueOnce(response({ code: 'UNAUTHENTICATED', message: '다시 로그인해 주세요.' }, 401))
    vi.stubGlobal('fetch', fetchMock)
    const onAuthFailure = vi.fn()
    const actor = userEvent.setup()
    const { rerender } = render(controls(9, vi.fn(), onAuthFailure))

    await actor.click(screen.getByRole('button', { name: '더 이전 뉴스 불러오기' }))
    expect(await screen.findByRole('status')).toHaveTextContent('이 게임의 과거 Steam 공식 공지를 모두 불러왔습니다.')

    rerender(controls(10, vi.fn(), onAuthFailure))
    await actor.click(screen.getByRole('button', { name: '더 이전 뉴스 불러오기' }))
    expect(onAuthFailure).toHaveBeenCalledWith(expect.objectContaining({ status: 401, code: 'UNAUTHENTICATED' }))
  })

  it.each([
    [429, 'ARCHIVE_RATE_LIMITED', '잠시 후 이전 Steam 공지를 다시 불러와 주세요.'],
    [503, 'ARCHIVE_UNAVAILABLE', '이전 Steam 공지를 불러오지 못했습니다.'],
  ])('HTTP %s를 사용자 안내로 표시한다', async (status, code, message) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ code, message: '' }, status)))
    const actor = userEvent.setup()
    render(controls(11))

    await actor.click(screen.getByRole('button', { name: '더 이전 뉴스 불러오기' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(message)
  })

  it('게임이 바뀌면 진행 중인 응답을 취소하고 이전 게임의 완료 상태를 지운다', async () => {
    let resolveRequest: ((value: Response) => void) | undefined
    const fetchMock = vi.fn().mockImplementation(() => new Promise<Response>(resolve => { resolveRequest = resolve }))
    vi.stubGlobal('fetch', fetchMock)
    const onLoaded = vi.fn()
    const actor = userEvent.setup()
    const { rerender } = render(controls(20, onLoaded))

    await actor.click(screen.getByRole('button', { name: '더 이전 뉴스 불러오기' }))
    const signal = fetchMock.mock.calls[0]?.[1]?.signal as AbortSignal
    rerender(<ArticleArchiveControls key={21} gameId={21} canLoad={false} exhausted token="test-token"
      onLoaded={onLoaded} onAuthFailure={vi.fn()} />)
    expect(signal.aborted).toBe(true)
    expect(await screen.findByRole('status')).toHaveTextContent('더 이상 불러올 과거 Steam 공지가 없습니다.')

    resolveRequest?.(response({ savedCount: 4, exhausted: true, totalPublishedCount: 24 }))
    expect(screen.getByRole('status')).toHaveTextContent('더 이상 불러올 과거 Steam 공지가 없습니다.')
    expect(onLoaded).not.toHaveBeenCalled()
  })
})
