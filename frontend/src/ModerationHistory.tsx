import { useState } from 'react'
import type { ModerationAction, ResultPage } from './reports'
import { actionLabels, statusLabels, targetLabels } from './reports'
import { LoadNotice, Pages, RestoreAction, actionStateText, useReportData } from './ReportCenterShared'
import type { Access } from './ReportCenterShared'
import { koreanDate } from './articles'

export default function ModerationHistory(props: Access) {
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
        <p>{actionStateText(entry)}</p>
        {entry.action === 'RECLASSIFY_ARTICLE' && <p>{entry.beforeState.article?.gameName ?? '미분류'} → {entry.afterState.article?.gameName}</p>}
        {!data.items.some(later => later.id > entry.id && later.targetType === entry.targetType && later.targetId === entry.targetId) && <RestoreAction
          entry={entry} {...props} onComplete={() => { setNotice('복구가 저장되었습니다.'); reload() }} onRefresh={reload} />}
      </li>)}</ul> : <p className="news-state">이 페이지에 표시할 처리 이력이 없습니다.</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}
