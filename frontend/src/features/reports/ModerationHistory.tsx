import { useState } from 'react'
import type { ModerationAction, ResultPage } from '../../shared/reports'
import { actionLabels, statusLabels, targetLabels } from '../../shared/reports'
import { ActionStateText, LoadNotice, Pages, RestoreAction, useReportData } from './ReportCenterShared'
import type { Access } from './ReportCenterShared'
import { useLocale } from '../../shared/i18n/LocaleContext'
import { IconLink } from '../../shared/components/IconAction'

export default function ModerationHistory(props: Access) {
  const { t, formatDateTime } = useLocale()
  const [page, setPage] = useState(0)
  const [restored, setRestored] = useState(false)
  const { data, error, reload } = useReportData<ResultPage<ModerationAction>>(`/admin/moderation-actions?page=${page}`, props)
  return <main className="news-layout report-layout">
    <div className="page-toolbar">
      <IconLink className="text-button back-to-list" icon="arrowLeft" label={t('adminBackToReports')} href="#/reports" />
    </div>
    <h1>{t('adminModerationHistory')}</h1>
    {restored && <p className="notice" role="status">{t('adminRestoreSaved')}</p>}
    {!data ? <LoadNotice error={error} reload={reload} /> : <>
      {data.items.length > 0 ? <ul className="report-list">{data.items.map(entry => <li className="report-entry" key={entry.id}>
        <div className="report-badges">
          <span className="report-badge">{t(actionLabels[entry.action])}</span>
          <span className="report-badge">{t('adminActionId', { id: entry.id })}</span>
        </div>
        <h2>{entry.beforeState.article?.title ?? t('adminTargetId', {
          target: t(targetLabels[entry.targetType]), id: entry.targetId,
        })}</h2>
        <div className="meta-chips">
          <span>{entry.reportId === null ? t('adminDirectAction') : t('adminReportId', { id: entry.reportId })}</span>
          <span>{t('adminActorId', { id: entry.actorId })}</span>
          <time dateTime={entry.createdAt}>{formatDateTime(entry.createdAt)}</time>
        </div>
        {entry.previousActionId !== null && <p>{t('adminPreviousAction', { id: entry.previousActionId })}</p>}
        <p className="report-text">{entry.reason}</p>
        {entry.beforeState.reportStatus && entry.afterState.reportStatus && <p>{t(statusLabels[entry.beforeState.reportStatus])} → {t(statusLabels[entry.afterState.reportStatus])}</p>}
        <p><ActionStateText entry={entry} /></p>
        {entry.action === 'RECLASSIFY_ARTICLE' && <p>{entry.beforeState.article?.gameName ?? t('adminUnclassified')} → {entry.afterState.article?.gameName ?? t('adminUnclassified')}</p>}
        {!data.items.some(later => later.id > entry.id && later.targetType === entry.targetType && later.targetId === entry.targetId) && <RestoreAction
          entry={entry} {...props} onComplete={() => { setRestored(true); reload() }} onRefresh={reload} />}
      </li>)}</ul> : <p className="news-state">{t('adminHistoryEmpty')}</p>}
      <Pages page={page} totalPages={data.totalPages} go={setPage} />
    </>}
  </main>
}
