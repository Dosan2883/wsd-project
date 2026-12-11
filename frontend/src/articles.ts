import type { PageResponse } from './api'
import type { Locale } from './i18n/types'

export type Game = { id: number; name: string; englishName?: string | null; steamAppId: number }
export type ArticleSummary = {
  id: number; title: string; excerpt: string; game: Game | null
  source: { code: string; name: string }; publishedAt: string; demo: boolean; thumbnailUrl?: string | null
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

export function trustedThumbnail(value?: string | null) {
  if (!value) return null
  try {
    const url = new URL(value)
    const host = url.hostname.toLowerCase()
    const allowed = host === 'steamstatic.com' || host.endsWith('.steamstatic.com')
      || host === 'steamusercontent.com' || host.endsWith('.steamusercontent.com') || host === 'steamcdn-a.akamaihd.net'
      || host === 'images.igdb.com'
    return allowed && url.protocol === 'https:' && !url.username && !url.password ? url.href : null
  } catch { return null }
}

export function safeHttpsLink(value?: string | null) {
  if (!value) return null
  try {
    const url = new URL(value)
    return url.protocol === 'https:' && !url.username && !url.password ? url.href : null
  } catch { return null }
}

export function safeHttpLink(value?: string | null) {
  if (!value || value.length > 2048) return null
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password ? url.href : null
  } catch { return null }
}
