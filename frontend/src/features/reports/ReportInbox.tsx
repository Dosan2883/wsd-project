import { useState } from 'react'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { IconLink } from '../../shared/components/IconAction'
import { statusLabels } from '../../shared/reports'
import type { InboxItem, ReportStatus, ResultPage } from '../../shared/reports'
import { LoadNotice, Pages, ReportDetailScreen, ReportEntry, useReportData } from './ReportCenterShared'
import type { Access } from './ReportCenterShared'

export default function ReportInbox(props: Access) {
  const { t } = useLocale()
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
    <div className="report-heading"><h1>{t('adminReports')}</h1><IconLink className="filter-button" icon="history" label={t('adminHistory')} href="#/moderation-actions" /></div>
    <div className="report-filters">
      <label>{t('adminReportStatus')} <select value={status} onChange={event => { setStatus(event.target.value as ReportStatus | ''); setPage(0) }}>
        <option value="">{t('adminAllStatuses')}</option>
        {Object.entries(statusLabels).map(([value, label]) => <option key={value} value={value}>{t(label)}</option>)}
      </select></label>
      <label>{t('adminReportSort')} <select value={sort} onChange={event => { setSort(event.target.value); setPage(0) }}>
        <option value="LATEST">{t('adminReportSortLatest')}</option><option value="MOST_REPORTED">{t('adminReportSortMost')}</option>
      </select></label>
    </div>
    {!data ? <LoadNotice error={error} reload={reload} /> : <>
      {data.items.length > 0 ? <ul className="report-list">{data.items.map(({ report, reportCount }) =>
        <ReportEntry key={report.id} report={report} count={reportCount} onOpen={() => open(report.id)} />)}</ul>
        : <p className="news-state">{t('adminReportsEmpty')}</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}
