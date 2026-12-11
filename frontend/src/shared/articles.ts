import type { PageResponse } from './api'
import type { Locale } from './i18n/types'
export { safeHttpLink, safeHttpsLink, trustedThumbnail } from './url'

export type Game = { id: number; name: string; englishName?: string | null; steamAppId: number }
export type ArticleSummary = {
  id: number; title: string; excerpt: string; game: Game | null
  source: { code: string; name: string }; publishedAt: string; thumbnailUrl?: string | null
}
export type ArticleDetail = Omit<ArticleSummary, 'excerpt'> & {
  body: string; originalUrl: string; createdAt: string
  bodyFormat?: 'PLAIN' | 'STEAM_BBCODE'; bodyBbcode?: string | null
}
export type ArticlePage = PageResponse<ArticleSummary> & {
  canLoadOlder?: boolean
  archiveExhausted?: boolean
  archiveGameId?: number | null
}

export function localizedGameName(game: Pick<Game, 'name' | 'englishName'>, locale: Locale) {
  return locale === 'en' && game.englishName?.trim() ? game.englishName : game.name
}

