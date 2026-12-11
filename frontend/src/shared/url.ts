const STEAM_MEDIA_HOSTS = ['steamstatic.com', 'steamusercontent.com', 'steamcdn-a.akamaihd.net']
const THUMBNAIL_HOSTS = [...STEAM_MEDIA_HOSTS, 'images.igdb.com']
const CONTROLS = /[\u0000-\u001f\u007f]/

export function hasControlCharacters(value: string) {
  return CONTROLS.test(value)
}

function hasHost(host: string, allowed: string[]) {
  return allowed.some(domain => host === domain || (domain !== 'steamcdn-a.akamaihd.net' && host.endsWith(`.${domain}`)))
}

function parseLink(value: string | null | undefined, options: { maxLength?: number; trim?: boolean; rejectControls?: boolean } = {}) {
  if (!value || (options.maxLength && value.length > options.maxLength) || (options.rejectControls && hasControlCharacters(value))) return null
  try {
    const url = new URL(options.trim ? value.trim() : value)
    if (!['http:', 'https:'].includes(url.protocol) || !url.hostname || url.username || url.password) return null
    return url
  } catch {
    return null
  }
}

export function safeHttpsLink(value?: string | null) {
  const url = parseLink(value)
  return url?.protocol === 'https:' ? url.href : null
}

export function safeHttpLink(value?: string | null) {
  return parseLink(value, { maxLength: 2048 })?.href ?? null
}

export function safeHttpsOrHttpLink(value?: string | null) {
  return parseLink(value, { maxLength: 2048, trim: true, rejectControls: true })?.href ?? null
}

export function trustedThumbnail(value?: string | null) {
  const url = parseLink(value)
  return url?.protocol === 'https:' && hasHost(url.hostname.toLowerCase(), THUMBNAIL_HOSTS) ? url.href : null
}

export function trustedSteamMedia(value?: string | null) {
  const safe = safeHttpsOrHttpLink(value)
  if (!safe) return null
  const url = new URL(safe)
  return url.protocol === 'https:' && (!url.port || url.port === '443')
    && hasHost(url.hostname.toLowerCase(), STEAM_MEDIA_HOSTS) ? url.href : null
}
