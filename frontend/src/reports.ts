import type { PageResponse } from './api'

export const reasonLabels = {
  WRONG_GAME: 'reasonWrongGame',
  INAPPROPRIATE: 'reasonInappropriate',
  SPAM: 'reasonSpam',
  OTHER: 'reasonOther',
} as const
export const statusLabels = { OPEN: 'adminReportOpen', RESOLVED: 'adminReportResolved', DISMISSED: 'adminReportDismissed' } as const
export const actionLabels = {
  HIDE_ARTICLE: 'adminHideArticle', RECLASSIFY_ARTICLE: 'adminReclassifyArticle', HIDE_COMMENT: 'adminHideComment',
  SUSPEND_USER: 'adminSuspendUser', DISMISS: 'adminDismissReport', RESTORE_ARTICLE: 'adminRestoreArticle',
  RESTORE_COMMENT: 'adminRestoreComment', RESTORE_USER: 'adminRestoreUser',
} as const
export const targetLabels = { ARTICLE: 'adminTargetArticle', COMMENT: 'adminTargetComment', USER: 'adminTargetUser' } as const
export type TargetType = keyof typeof targetLabels
export const commentStatuses = { ACTIVE: 'adminPublic', DELETED: 'adminDeleted', HIDDEN: 'adminHidden' } as const
export const userStatuses = { ACTIVE: 'accountActive', SUSPENDED: 'accountSuspended' } as const

export type ReportReason = keyof typeof reasonLabels
export type ReportStatus = keyof typeof statusLabels
export type ActionKind = keyof typeof actionLabels
export type ArticleState = {
  id: number; title: string; excerpt: string; gameId: number | null; gameName: string | null
  status: 'PUBLISHED' | 'HIDDEN'; version: number
}
export type CommentState = { id: number; articleId: number; userId: number; body: string; status: keyof typeof commentStatuses; version: number }
export type UserState = { id: number; status: keyof typeof userStatuses; version: number; suspensionReason: string | null; suspendedAt: string | null }
export type UserSnapshot = { user: UserState; evidence: CommentState }
type ReportFields = {
  id: number; reporterId: number; targetId: number; reasonCode: ReportReason; description: string | null
  status: ReportStatus; version: number; resolvedAt: string | null; resolutionNote: string | null; createdAt: string
}
export type Report = ReportFields & (
  { targetType: 'ARTICLE'; targetSnapshot: ArticleState } |
  { targetType: 'COMMENT'; targetSnapshot: CommentState; commentId: number } |
  { targetType: 'USER'; targetSnapshot: UserSnapshot; reportedUserId: number; evidenceCommentId: number }
)
export type InboxItem = { report: Report; reportCount: number }
export type ReportDetail = InboxItem & { current: ArticleState | CommentState | UserState }
type AuditState = { article?: ArticleState | null; comment?: CommentState | null; user?: UserState | null; reportStatus: ReportStatus | null; reportVersion: number | null }
export type ModerationAction = {
  id: number; reportId: number | null; previousActionId: number | null; actorId: number; action: ActionKind; reason: string; createdAt: string
  targetType: TargetType; targetId: number
  beforeState: AuditState; afterState: AuditState
}
export type ResultPage<T> = PageResponse<T>

export type ManagedUser = UserState & { email: string; role: 'USER' | 'ADMIN' }
export type AdministrativeResult = { targetType: TargetType; targetId: number; version: number; status: string; actionId: number }
