import { ApiError } from '../api'
import type { Locale, MessageKey, Translate } from './types'

const errors: ReadonlyMap<string, MessageKey> = new Map([
  ['REQUEST_FAILED', 'requestFailed'], ['INVALID_ARTICLE', 'errArticle'],
  ['NETWORK_ERROR', 'errNetwork'], ['INVALID_RESPONSE', 'errResponse'],
  ['UNAUTHENTICATED', 'errUnauthenticated'], ['FORBIDDEN', 'errForbidden'],
  ['ACCOUNT_SUSPENDED', 'errSuspended'], ['INVALID_CREDENTIALS', 'errCredentials'],
  ['EMAIL_ALREADY_EXISTS', 'errExistingEmail'], ['INVALID_PASSWORD', 'errPassword'],
  ['VALIDATION_ERROR', 'errValidation'], ['INVALID_REQUEST', 'errRequest'], ['INVALID_PARAMETER', 'errParameter'],
  ['ARTICLE_NOT_FOUND', 'errArticle'], ['GAME_NOT_FOUND', 'errGame'], ['USER_NOT_FOUND', 'errUser'],
  ['COMMENT_NOT_FOUND', 'errComment'], ['COMMENT_NOT_OWNED', 'errCommentOwner'], ['COMMENT_DELETED', 'errCommentDeleted'],
  ['REPORT_NOT_FOUND', 'errReport'], ['DUPLICATE_REPORT', 'errDuplicateReport'], ['REPORT_CLOSED', 'errClosedReport'],
  ['TARGET_NOT_FOUND', 'errTarget'], ['INVALID_ACTION', 'errAction'], ['INVALID_EVIDENCE', 'errEvidence'],
  ['INVALID_VERSION', 'errVersion'], ['INVALID_REASON', 'errReason'], ['GAME_UNCHANGED', 'errSameGame'],
  ['STATE_CONFLICT', 'errConflict'], ['LAST_ACTIVE_ADMIN', 'errLastAdmin'], ['SELF_SUSPENSION', 'errSelfSuspension'],
  ['INGESTION_RUNNING', 'errIngestionRunning'], ['INGESTION_DISABLED', 'errIngestionDisabled'], ['SOURCE_DISABLED', 'errSourceDisabled'],
  ['STEAM_STORE_UNAVAILABLE', 'errSteamStore'], ['IGDB_DISABLED', 'errIgdbDisabled'], ['IGDB_SYNC_RUNNING', 'errIgdbRunning'],
  ['ITAD_DISABLED', 'errItadDisabled'], ['ITAD_SYNC_RUNNING', 'errItadRunning'], ['UNSUPPORTED_PRICE_COUNTRY', 'errPriceCountry'],
  ['SYNC_RUNNING', 'errSyncRunning'], ['SYNC_UNAVAILABLE', 'errSyncUnavailable'],
  ['ARCHIVE_RATE_LIMITED', 'archiveRateLimited'], ['ARCHIVE_UNAVAILABLE', 'archiveUnavailable'],
])

export function errorMessage(error: unknown, fallback: MessageKey, locale: Locale, t: Translate) {
  if (!(error instanceof ApiError)) return t(fallback)
  const key = errors.get(error.code)
  if (key && (locale === 'en' || !error.message.trim())) return t(key)
  return error.message.trim() ? error.message : t(fallback)
}

const fieldMessages: Record<string, MessageKey> = {
  email: 'fieldEmail', password: 'errPassword', reason: 'errReason',
}

export function validationFields(fields: Record<string, string>, locale: Locale, t: Translate) {
  if (locale === 'ko') return fields
  return Object.fromEntries(Object.entries(fields).map(([field]) => [field,
    t(Object.hasOwn(fieldMessages, field) ? fieldMessages[field] : 'errValidation'),
  ]))
}
