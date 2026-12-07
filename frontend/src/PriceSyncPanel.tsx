import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { koreanDate } from './articles'

type PriceSyncSummary = { total: number; available: number; noListing: number; unmapped: number; failed: number }

export default function PriceSyncPanel({ token, onAuthFailure }: { token: string; onAuthFailure: (failure: ApiError) => void }) {
  const [pending, setPending] = useState(false)
  const [completed, setCompleted] = useState<{ summary: PriceSyncSummary; finishedAt: string } | null>(null)
  const [error, setError] = useState('')
  const request = useRef<AbortController | null>(null)

  useEffect(() => {
    setPending(false)
    setCompleted(null)
    setError('')
    return () => request.current?.abort()
  }, [token])

  async function sync() {
    if (request.current && !request.current.signal.aborted) return
    const controller = new AbortController()
    request.current = controller
    setPending(true)
    setError('')
    try {
      const summary = await api<PriceSyncSummary>('/admin/prices/sync', { method: 'POST', token, signal: controller.signal })
      if (!controller.signal.aborted) setCompleted({ summary, finishedAt: new Date().toISOString() })
    } catch (caught) {
      if (controller.signal.aborted) return
      if (caught instanceof ApiError && (caught.status === 401 || caught.code === 'ACCOUNT_SUSPENDED')) onAuthFailure(caught)
      else setError(caught instanceof ApiError ? caught.message : '가격 정보를 동기화하지 못했습니다.')
    } finally {
      if (request.current === controller) request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <section className="price-sync-section" aria-labelledby="price-sync-title">
    <div className="ingestion-controls"><h2 id="price-sync-title">가격·할인 정보 동기화(ITAD)</h2>
      <button className="primary-button ingestion-start" disabled={pending} onClick={() => { void sync() }}>{pending ? '가격 정보 동기화 중…' : '전체 가격 정보 동기화'}</button>
    </div>
    {error && <p className="error" role="alert">{error}</p>}
    {completed && <div className="notice" role="status">
      <p>전체 {completed.summary.total} · 가격 확인 {completed.summary.available} · 판매 정보 없음 {completed.summary.noListing} · 미연결 {completed.summary.unmapped} · 실패 {completed.summary.failed}</p>
      <p>최근 수동 실행 완료 <time dateTime={completed.finishedAt}>{koreanDate(completed.finishedAt)}</time> (한국 시간)</p>
    </div>}
  </section>
}
