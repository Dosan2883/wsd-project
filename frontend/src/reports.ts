export const reasonLabels = {
  WRONG_GAME: '게임 분류 오류',
  INAPPROPRIATE: '부적절한 내용',
  SPAM: '광고·스팸',
  OTHER: '기타',
}
export const statusLabels = { OPEN: '접수', RESOLVED: '처리 완료', DISMISSED: '기각' }
export const actionLabels = {
  HIDE_ARTICLE: '뉴스 숨김', RECLASSIFY_ARTICLE: '게임 분류 정정', HIDE_COMMENT: '댓글 숨김', SUSPEND_USER: '사용자 정지', DISMISS: '기각',
  RESTORE_ARTICLE: '뉴스 복구', RESTORE_COMMENT: '댓글 복구', RESTORE_USER: '사용자 정지 해제',
}
export const targetLabels = { ARTICLE: '뉴스', COMMENT: '댓글', USER: '사용자' }
export type TargetType = keyof typeof targetLabels
export const commentStatuses = { ACTIVE: '공개', DELETED: '삭제', HIDDEN: '숨김' }
export const userStatuses = { ACTIVE: '활성', SUSPENDED: '정지' }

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
export type ResultPage<T> = { items: T[]; page: number; size: number; totalElements: number; totalPages: number }

export type ManagedUser = UserState & { email: string; role: 'USER' | 'ADMIN' }
export type AdministrativeResult = { targetType: TargetType; targetId: number; version: number; status: string; actionId: number }
