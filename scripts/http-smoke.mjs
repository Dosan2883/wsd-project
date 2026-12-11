// 로컬 Vite 프록시와 실행 중인 백엔드를 검증하며 테스트 회원 한 명을 생성한다.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const base = process.env.SMOKE_BASE_URL ?? 'http://127.0.0.1:5173'
const target = new URL(base)
assert(['127.0.0.1', 'localhost', '[::1]'].includes(target.hostname), 'HTTP 검증은 로컬 서버에서만 실행할 수 있습니다.')
const email = `smoke-${randomUUID()}@example.invalid`
const password = randomUUID()
let checks = 0

async function request(path, expected, options = {}) {
  const result = await fetch(`${base}/api${path}`, {
    method: options.method ?? (options.body ? 'POST' : 'GET'),
    headers: { ...(options.body ? { 'Content-Type': 'application/json' } : {}), ...(options.token ? { Authorization: `Bearer ${options.token}` } : {}) },
    body: options.body ? JSON.stringify(options.body) : undefined,
    signal: AbortSignal.timeout(10000),
    redirect: 'error',
  })
  assert.equal(result.status, expected, `${path} status`)
  checks++
  return result.json()
}

assert.equal((await fetch(base)).status, 200)
await request('/health', 200)
await request('/me', 401)
await request('/admin/ingestions', 401)
const member = await request('/auth/signup', 201, { body: { email, password } })
assert.equal(member.role, 'USER')
assert.equal(member.status, 'ACTIVE')
assert.equal(member.passwordHash, undefined)
await request('/auth/signup', 409, { body: { email: email.toUpperCase(), password } })
await request('/auth/signup', 400, { body: { email: `admin-${email}`, password, role: 'ADMIN' } })
await request('/auth/login', 401, { body: { email, password: 'incorrect-password' } })
const session = await request('/auth/login', 200, { body: { email, password } })
const me = await request('/me', 200, { token: session.accessToken })
assert.equal(me.id, member.id)
await request('/admin/access', 403, { token: session.accessToken })
const games = await request('/games', 200)
const catalog = await request('/games/catalog?size=10', 200)
const bookmarks = await request('/me/bookmarks?size=10', 200, { token: session.accessToken })
const priceCountries = await request('/prices/countries', 200)
const syncStatus = await request('/system/sync-status', 200)
const articles = await request('/articles', 200)
await request('/articles?size=51', 400)
assert(Array.isArray(articles.items))
assert(Array.isArray(games))
assert(Array.isArray(catalog.items))
assert(Array.isArray(bookmarks.items))
assert.equal(typeof priceCountries.enabled, 'boolean')
assert.equal(typeof priceCountries.defaultCountry, 'string')
assert(Array.isArray(priceCountries.countries))
assert.equal(typeof syncStatus.status, 'string')
const gameId = catalog.items[0]?.id ?? games[0]?.id
if (gameId !== undefined) {
  const game = await request(`/games/${gameId}?country=${encodeURIComponent(priceCountries.defaultCountry)}`, 200)
  const prices = await request(`/games/${gameId}/prices?country=${encodeURIComponent(priceCountries.defaultCountry)}`, 200)
  const gameArticles = await request(`/articles?gameId=${gameId}`, 200)
  await request(`/games/${gameId}/news/archive?count=20`, 401, { method: 'POST' })
  assert.equal(game.id, gameId)
  assert(Array.isArray(prices.offers))
  assert.equal(typeof prices.offerCount, 'number')
  assert.equal(typeof gameArticles.canLoadOlder, 'boolean')
  assert.equal(typeof gameArticles.archiveExhausted, 'boolean')
}
for (const item of articles.items.slice(0, 3)) {
  const detail = await request(`/articles/${item.id}`, 200)
  assert.equal(detail.title, item.title)
  assert.equal(typeof detail.body, 'string')
  if (item.game) {
    const filtered = await request(`/articles?gameId=${item.game.id}`, 200)
    assert(filtered.items.every(article => article.game?.id === item.game.id))
  }
}
const segments = session.accessToken.split('.')
const payload = JSON.parse(Buffer.from(segments[1], 'base64url').toString())
payload.sub = '999999'
segments[1] = Buffer.from(JSON.stringify(payload)).toString('base64url')
await request('/me', 401, { token: segments.join('.') })
console.log(`HTTP 검증 통과: 화면 및 Vite 프록시를 통한 API ${checks}건. 로컬 테스트 회원 1명을 생성했습니다.`)
