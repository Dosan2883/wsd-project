import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'

type SyncResult = { total: number; synced: number; unmapped: number; failed: number; errors: { gameId: number; message: string }[] }

export default function IgdbSyncPanel({ token, onAuthFailure }: { token: string; onAuthFailure: (failure: ApiError) => void }) {
  const [pending, setPending] = useState(false)
  const [result, setResult] = useState<SyncResult | null>(null)
  const [error, setError] = useState('')
  const request = useRef<AbortController | null>(null)

  useEffect(() => {
    setPending(false); setResult(null); setError('')
    return () => request.current?.abort()
  }, [token])

  async function sync() {
    if (request.current && !request.current.signal.aborted) return
    const controller = new AbortController(); request.current = controller
    setPending(true); setResult(null); setError('')
    try {
      const completed = await api<SyncResult>('/admin/games/sync-igdb', { method: 'POST', token, signal: controller.signal })
      if (!controller.signal.aborted) setResult(completed)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = caught as ApiError
      if (failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED') onAuthFailure(failure)
      else setError(failure.message)
    } finally {
      if (request.current === controller) request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className="igdb-sync-section" aria-labelledby="igdb-sync-title">
    <div className="ingestion-controls"><div><h2 id="igdb-sync-title">IGDB 게임 정보 동기화</h2><p>등록된 게임의 소개·출시일·장르·플랫폼과 개발사·배급사 정보를 갱신합니다.</p></div>
      <button className="primary-button ingestion-start" disabled={pending} onClick={() => { void sync() }}>{pending ? '게임 정보 동기화 중…' : '전체 게임 정보 동기화'}</button>
    </div>
    {error && <p className="error" role="alert">{error}</p>}
    {result && <div className="notice" role="status"><p>IGDB 동기화 결과: 전체 {result.total} · 성공 {result.synced} · 미매핑 {result.unmapped} · 실패 {result.failed}</p>
      {result.errors.length > 0 && <ul>{result.errors.map((item, index) => <li key={`${item.gameId}-${index}`}><a href={`#/games/${item.gameId}`}>게임 #{item.gameId}</a>: {item.message}</li>)}</ul>}
    </div>}
  </section>
}
