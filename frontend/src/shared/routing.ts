export function hashUrl(hash: string, origin = window.location.origin) {
  const route = hash.startsWith('#') ? hash.slice(1) : hash
  return new URL(route || '/', origin)
}
