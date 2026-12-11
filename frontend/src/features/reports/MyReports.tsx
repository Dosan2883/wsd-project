import { useState } from 'react'
import { useLocale } from '../../shared/i18n/LocaleContext'
import type { Report, ResultPage } from '../../shared/reports'
import { LoadNotice, Pages, ReportEntry, useReportData } from './ReportCenterShared'
import type { Access } from './ReportCenterShared'

export default function MyReports(props: Access) {
  const { t } = useLocale()
  const [page, setPage] = useState(0)
  const { data, error, reload } = useReportData<ResultPage<Report>>(`/me/reports?page=${page}`, props)
  return <main className="news-layout report-layout">
    <h1>{t('myReportsHeading')}</h1>
    {!data ? <LoadNotice error={error} reload={reload} /> : <>
      {data.items.length > 0 ? <ul className="report-list">{data.items.map(report => <ReportEntry key={report.id} report={report} />)}</ul>
        : <p className="news-state">{t('myReportsEmpty')}</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}
