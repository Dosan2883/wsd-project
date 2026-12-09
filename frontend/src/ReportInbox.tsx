import { useState } from 'react'
import { statusLabels } from './reports'
import type { InboxItem, ReportStatus, ResultPage } from './reports'
import { LoadNotice, Pages, ReportDetailScreen, ReportEntry, useReportData } from './ReportCenterShared'
import type { Access } from './ReportCenterShared'

export default function ReportInbox(props: Access) {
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
