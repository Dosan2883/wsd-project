import { useState } from 'react'
import type { Report, ResultPage } from './reports'
import { LoadNotice, Pages, ReportEntry, useReportData } from './ReportCenterShared'
import type { Access } from './ReportCenterShared'

export default function MyReports(props: Access) {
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
