import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { koreanDate } from './articles'
import type { Game } from './articles'
import { actionLabels, commentStatuses, reasonLabels, statusLabels, targetLabels, userStatuses } from './reports'
import type { ActionKind, InboxItem, ModerationAction, Report, ReportDetail, ReportStatus, ResultPage, UserSnapshot } from './reports'
import AdminActionForm from './AdminActionForm'

type Access = { token: string; onAuthFailure: (failure: ApiError) => void }

function isAuthFailure(failure: ApiError) {
  return failure.status === 401 || failure.code === 'ACCOUNT_SUSPENDED'
}

function useReportData<T>(path: string | null, { token, onAuthFailure }: Access) {
  const [result, setResult] = useState<{ path: string; data?: T; error?: string } | null>(null)
  const [refresh, setRefresh] = useState(0)
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    api<T>(path, { token, signal: controller.signal }).then(data => {
      if (!controller.signal.aborted) setResult({ path, data })
    }).catch((failure: ApiError) => {
      if (controller.signal.aborted) return
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setResult({ path, error: failure.message })
    })
    return () => controller.abort()
  }, [path, token, onAuthFailure, refresh])

  function reload() { setResult(null); setRefresh(value => value + 1) }
  return { ...(result && result.path === path ? result : null), reload }
}

function LoadNotice({ error, reload }: { error?: string; reload: () => void }) {
  return error ? <div className="news-state">
    <p className="error" role="alert">{error}</p>
    <button type="button" className="filter-button" onClick={reload}>다시 시도</button>
  </div> : <p className="news-state news-loading" role="status"><span className="news-spinner" aria-hidden="true" />불러오는 중입니다…</p>
}

function Pages({ page, totalPages, go }: { page: number; totalPages: number; go: (page: number) => void }) {
  if (page === 0 && totalPages <= 1) return null
  return <nav className="pagination" aria-label="신고 페이지">
    <button type="button" className="filter-button" disabled={page === 0} onClick={() => go(page - 1)}>이전</button>
    <span aria-current="page">{page + 1} 페이지</span>
    <button type="button" className="filter-button" disabled={page + 1 >= totalPages} onClick={() => go(page + 1)}>다음</button>
  </nav>
}

function ReportEntry({ report, count, onOpen }: { report: Report; count?: number; onOpen?: () => void }) {
  const title = report.targetType === 'ARTICLE' ? report.targetSnapshot.title : `${targetLabels[report.targetType]} #${report.targetId}`
  return <li className="report-entry">
    <div className="report-badges">
      <span className={`report-badge ${report.status.toLowerCase()}`}>{statusLabels[report.status]}</span>
      {count !== undefined && <span className="report-badge">신고 {count}건</span>}
    </div>
    <h2>{onOpen ? <button className="report-title-button" type="button" onClick={onOpen}>{title}</button> : title}</h2>
    <p>{reasonLabels[report.reasonCode]} · <time dateTime={report.createdAt}>{koreanDate(report.createdAt)}</time></p>
    {report.resolutionNote && <p className="report-text">처리 사유 · {report.resolutionNote}</p>}
  </li>
}

export function MyReports(props: Access) {
  const [page, setPage] = useState(0)
  const { data, error, reload } = useReportData<ResultPage<Report>>(`/me/reports?page=${page}`, props)
  return <main className="news-layout report-layout">
    <h1>내 신고</h1>
    {!data ? <LoadNotice error={error} reload={reload} /> : <>
      {data.items.length > 0 ? <ul className="report-list">{data.items.map(report => <ReportEntry key={report.id} report={report} />)}</ul>
        : <p className="news-state">이 페이지에 표시할 신고가 없습니다.</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}

export function ReportInbox(props: Access) {
  const [status, setStatus] = useState<ReportStatus | ''>('OPEN')
  const [sort, setSort] = useState('LATEST')
  const [page, setPage] = useState(0)
  const [selected, setSelected] = useState<number | null>(null)
  const params = new URLSearchParams({ sort, page: String(page) })
  if (status) params.set('status', status)
  const { data, error, reload } = useReportData<ResultPage<InboxItem>>(
    selected === null ? `/admin/reports?${params}` : null, props)

  function open(id: number) { setSelected(id); reload() }

  if (selected !== null) return <ReportDetailScreen id={selected} goBack={() => setSelected(null)} {...props} />

  return <main className="news-layout report-layout">
    <div className="report-heading"><h1>신고 관리</h1><a className="filter-button" href="#/moderation-actions">처리 이력</a></div>
    <div className="report-filters">
      <label>신고 상태 <select value={status} onChange={event => { setStatus(event.target.value as ReportStatus | ''); setPage(0) }}>
        <option value="">전체 상태</option>
        {Object.entries(statusLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
      <label>정렬 <select value={sort} onChange={event => { setSort(event.target.value); setPage(0) }}>
        <option value="LATEST">최신순</option><option value="MOST_REPORTED">다수 신고순</option>
      </select></label>
    </div>
    {!data ? <LoadNotice error={error} reload={reload} /> : <>
      {data.items.length > 0 ? <ul className="report-list">{data.items.map(({ report, reportCount }) =>
        <ReportEntry key={report.id} report={report} count={reportCount} onOpen={() => open(report.id)} />)}</ul>
        : <p className="news-state">이 페이지에 표시할 신고가 없습니다.</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}

function TargetComparison({ heading, state }: { heading: string; state: ReportDetail['current'] | UserSnapshot }) {
  return <section className="report-state">
    <h2>{heading}</h2>
    {'title' in state ? <>
      <h3>{state.title}</h3>
      <p>{state.gameName ?? '미분류'} · {state.status === 'PUBLISHED' ? '공개' : '숨김'}</p>
      <p className="report-text">{state.excerpt}</p>
    </> : 'evidence' in state ? <>
      <p>사용자 #{state.user.id} · {userStatuses[state.user.status]}</p>
      <h3>근거 댓글 #{state.evidence.id}</h3>
      <p className="report-text">{state.evidence.body}</p>
    </> : 'body' in state ? <>
      <p>댓글 #{state.id} · {commentStatuses[state.status]}</p>
      {state.status !== 'DELETED' && <p className="report-text">{state.body}</p>}
    </> : <>
      <p>사용자 #{state.id} · {userStatuses[state.status]}</p>
      {state.suspensionReason && <p className="report-text">정지 사유 · {state.suspensionReason}</p>}
    </>}
  </section>
}

function ReportDetailScreen({ id, goBack, ...access }: Access & { id: number; goBack: () => void }) {
  const { data, error, reload } = useReportData<ReportDetail>(`/admin/reports/${id}`, access)
  const [updated, setUpdated] = useState<ReportDetail | null>(null)
  const detail = updated ?? data
  return <main className="news-layout report-layout">
    <button className="text-button back-to-list" type="button" onClick={goBack}>← 신고함으로</button>
    <h1>신고 상세</h1>
    {!detail ? <LoadNotice error={error} reload={reload} /> : <>
      <ul className="report-list"><ReportEntry report={detail.report} count={detail.reportCount} /></ul>
      {detail.report.description && <p className="report-text report-description">{detail.report.description}</p>}
      <div className="report-comparison">
        <TargetComparison heading={`접수 당시 ${targetLabels[detail.report.targetType]}`} state={detail.report.targetSnapshot} />
        <TargetComparison heading={`현재 ${targetLabels[detail.report.targetType]}`} state={detail.current} />
      </div>
      {updated && <p className="notice" role="status">신고 처리가 저장되었습니다.</p>}
      {detail.report.status === 'OPEN' && <ModerationForm detail={detail} {...access} onComplete={setUpdated} onRefresh={reload} />}
    </>}
  </main>
}

function ModerationForm({ detail, token, onAuthFailure, onComplete, onRefresh }: Access & {
  detail: ReportDetail; onComplete: (detail: ReportDetail) => void; onRefresh: () => void
}) {
  const [action, setAction] = useState<ActionKind | ''>('')
  const [gameId, setGameId] = useState('')
  const [reason, setReason] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const request = useRef<AbortController | null>(null)
  const isReclassification = action === 'RECLASSIFY_ARTICLE'
  const limit = action === 'SUSPEND_USER' ? 500 : 1000
  const selections: ActionKind[] = ['DISMISS']
  if (detail.report.targetType === 'ARTICLE' && detail.current.status === 'PUBLISHED') selections.unshift('HIDE_ARTICLE', 'RECLASSIFY_ARTICLE')
  if (detail.report.targetType === 'COMMENT' && detail.current.status === 'ACTIVE') selections.unshift('HIDE_COMMENT')
  if (detail.report.targetType === 'USER' && detail.current.status === 'ACTIVE') selections.unshift('SUSPEND_USER')
  const currentGameId = 'gameId' in detail.current ? detail.current.gameId : null
  const games = useReportData<Game[]>(isReclassification ? '/games' : null, { token, onAuthFailure })
  useEffect(() => () => request.current?.abort(), [])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (request.current || !action || !reason.trim() || reason.length > limit || (isReclassification && !gameId)) return
    const controller = new AbortController()
    request.current = controller
    setError(null)
    setPending(true)
    const dismissal = action === 'DISMISS'
    const targetVersion = detail.report.targetType === 'ARTICLE'
      ? { articleVersion: detail.current.version } : { targetVersion: detail.current.version }
    const versions = { reason: reason.trim(), reportVersion: detail.report.version, ...targetVersion }
    try {
      const result = await api<ReportDetail>(`/admin/reports/${detail.report.id}/${dismissal ? 'dismiss' : 'resolve'}`, {
        method: 'POST', token, signal: controller.signal,
        body: dismissal ? versions : { ...versions, action, ...(isReclassification ? { gameId: Number(gameId) } : {}) },
      })
      if (!controller.signal.aborted) onComplete(result)
    } catch (caught) {
      if (controller.signal.aborted) return
      const failure = caught as ApiError
      if (isAuthFailure(failure)) onAuthFailure(failure)
      else setError(failure)
    } finally {
      request.current = null
      if (!controller.signal.aborted) setPending(false)
    }
  }

  return <form className="report-form report-decision" onSubmit={submit}>
    <label htmlFor="moderation-action">처리 방식</label>
    <select id="moderation-action" required value={action} disabled={pending} onChange={event => { setAction(event.target.value as ActionKind); setGameId('') }}>
      <option value="">선택해 주세요</option>
      {selections.map(value => <option key={value} value={value}>{actionLabels[value]}</option>)}
    </select>
    {isReclassification && <>
      <label htmlFor="moderation-game">정정할 게임</label>
      <select id="moderation-game" required value={gameId} disabled={pending || !games.data} onChange={event => setGameId(event.target.value)}>
        <option value="">{games.data ? '게임을 선택해 주세요' : '게임을 불러오는 중…'}</option>
        {games.data?.filter(game => game.id !== currentGameId).map(game => <option key={game.id} value={game.id}>{game.name}</option>)}
      </select>
      {games.error && <LoadNotice error={games.error} reload={games.reload} />}
    </>}
    <label htmlFor="moderation-reason">처리 사유</label>
    <textarea id="moderation-reason" rows={3} maxLength={limit} required value={reason} disabled={pending} onChange={event => setReason(event.target.value)} />
    {reason.length > limit && <p className="field-help">처리 사유는 {limit}자 이하로 입력해 주세요.</p>}
    {error && <p className="error" role="alert">{error.message}</p>}
    {error?.status === 409 && <button className="text-button" type="button" onClick={onRefresh}>상세 새로고침</button>}
    <button className="filter-button" type="submit" disabled={pending || !action || !reason.trim() || reason.length > limit || error?.status === 409 || (isReclassification && !gameId)}>
      {pending ? '저장 중…' : '처리 저장'}
    </button>
  </form>
}

export function ModerationHistory(props: Access) {
  const [page, setPage] = useState(0)
  const [notice, setNotice] = useState('')
  const { data, error, reload } = useReportData<ResultPage<ModerationAction>>(`/admin/moderation-actions?page=${page}`, props)
  return <main className="news-layout report-layout">
    <a className="text-button back-to-list" href="#/reports">← 신고함으로</a>
    <h1>신고 처리 이력</h1>
    {notice && <p className="notice" role="status">{notice}</p>}
    {!data ? <LoadNotice error={error} reload={reload} /> : <>
      {data.items.length > 0 ? <ul className="report-list">{data.items.map(entry => <li className="report-entry" key={entry.id}>
        <h2>{actionLabels[entry.action]} · {entry.beforeState.article?.title ?? `${targetLabels[entry.targetType]} #${entry.targetId}`}</h2>
        <p>조치 #{entry.id} · {entry.reportId === null ? '직접 관리' : `신고 #${entry.reportId}`} · 관리자 #{entry.actorId} · <time dateTime={entry.createdAt}>{koreanDate(entry.createdAt)}</time></p>
        {entry.previousActionId !== null && <p>이전 조치 #{entry.previousActionId} 복구</p>}
        <p className="report-text">{entry.reason}</p>
        {entry.beforeState.reportStatus && entry.afterState.reportStatus && <p>{statusLabels[entry.beforeState.reportStatus]} → {statusLabels[entry.afterState.reportStatus]}</p>}
        <p>{actionState(entry, 'beforeState')} → {actionState(entry, 'afterState')}</p>
        {entry.action === 'RECLASSIFY_ARTICLE' && <p>{entry.beforeState.article?.gameName ?? '미분류'} → {entry.afterState.article?.gameName}</p>}
        {!data.items.some(later => later.id > entry.id && later.targetType === entry.targetType && later.targetId === entry.targetId) && <RestoreAction
          entry={entry} {...props} onComplete={() => { setNotice('복구가 저장되었습니다.'); reload() }} onRefresh={reload} />}
      </li>)}</ul> : <p className="news-state">이 페이지에 표시할 처리 이력이 없습니다.</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}

function actionState(entry: ModerationAction, side: 'beforeState' | 'afterState') {
  const state = entry[side]
  if (state.article) return state.article.status === 'PUBLISHED' ? '공개' : '숨김'
  if (state.comment) return commentStatuses[state.comment.status]
  if (state.user) return userStatuses[state.user.status]
  return '상태 기록 없음'
}

function RestoreAction({ entry, onComplete, onRefresh, ...access }: Access & {
  entry: ModerationAction; onComplete: () => void; onRefresh: () => void
}) {
  const [open, setOpen] = useState(false)
  const state = entry.afterState
  let target: { resource: string; version: number; label: string } | null = null
  if (entry.action === 'HIDE_ARTICLE' && state.article?.status === 'HIDDEN') {
    target = { resource: 'articles', version: state.article.version, label: '뉴스 복구' }
  }
  if (entry.action === 'HIDE_COMMENT' && state.comment?.status === 'HIDDEN') {
    target = { resource: 'comments', version: state.comment.version, label: '댓글 복구' }
  }
  if (entry.action === 'SUSPEND_USER' && state.user?.status === 'SUSPENDED') {
    target = { resource: 'users', version: state.user.version, label: '정지 해제' }
  }
  if (!target) return null
  return open ? <AdminActionForm {...access} path={`/admin/${target.resource}/${entry.targetId}/restore`}
    version={target.version} previousActionId={entry.id} label={target.label} onComplete={onComplete}
    onCancel={() => setOpen(false)} onRefresh={onRefresh} />
    : <button className="filter-button" type="button" onClick={() => setOpen(true)}>{target.label}</button>
}
