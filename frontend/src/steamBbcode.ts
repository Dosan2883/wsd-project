export type TextNode = { type: 'text'; text: string }
export type ImageNode = { type: 'image'; src: string; alt?: string }
export type BbNode = TextNode
  | { type: 'br' }
  | { type: 'hr' }
  | { type: 'heading'; level: 1 | 2 | 3 | 4 | 5 | 6; children: BbNode[] }
  | { type: 'paragraph'; align?: 'left' | 'center' | 'right'; children: BbNode[] }
  | { type: 'style'; kind: 'b' | 'i' | 'u' | 's' | 'code'; children: BbNode[] }
  | { type: 'list'; ordered: boolean; items: BbNode[][] }
  | { type: 'quote'; author?: string; children: BbNode[] }
  | { type: 'spoiler'; children: BbNode[] }
  | { type: 'expand'; title?: string; children: BbNode[] }
  | { type: 'callout'; children: BbNode[] }
  | { type: 'table'; rows: { header: boolean; cells: BbNode[][] }[] }
  | { type: 'link'; href: string; children: BbNode[] }
  | ImageNode
  | { type: 'carousel'; images: ImageNode[] }
  | { type: 'video'; mp4?: string; webm?: string; poster?: string }
  | { type: 'youtube'; videoId: string }

const MAX_INPUT = 200_000
const MAX_DEPTH = 16
const MAX_NODES = 5000
const MAX_TAG = 4096
const CLAN = 'https://clan.fastly.steamstatic.com/images/'
const CONTROLS = /[\u0000-\u001f\u007f]/
const CLAN_MACRO = /^\{STEAM_CLAN_(?:LOC_)?IMAGE\}\//i

export function safeHttpsOrHttpLink(value?: string | null): string | null {
  if (!value || value.length > 2048 || CONTROLS.test(value)) return null
  try {
    const url = new URL(value.trim())
    return (url.protocol === 'https:' || url.protocol === 'http:') && Boolean(url.hostname)
      && !url.username && !url.password ? url.href : null
  } catch { return null }
}

export function trustedSteamMedia(value?: string | null): string | null {
  const safe = safeHttpsOrHttpLink(value)
  if (!safe) return null
  const url = new URL(safe)
  const host = url.hostname.toLowerCase()
  const allowed = host === 'steamstatic.com' || host.endsWith('.steamstatic.com')
    || host === 'steamusercontent.com' || host.endsWith('.steamusercontent.com')
    || host === 'steamcdn-a.akamaihd.net'
  return allowed && url.protocol === 'https:' && (!url.port || url.port === '443') ? url.href : null
}

export function parseYoutubeId(value?: string | null): string | null {
  if (!value || value.length > 100 || CONTROLS.test(value)) return null
  const id = value.split(';', 1)[0].trim()
  return /^[A-Za-z0-9_-]{11}$/.test(id) ? id : null
}

type Attributes = { values: Record<string, string>; shorthand?: string }
type Element = { kind: 'element'; name: string; attrs: Attributes; children: Intermediate[]; closed: boolean; literal?: boolean }
type RawText = { kind: 'text'; text: string; literal?: boolean }
type Intermediate = Element | RawText
type Tag = { name: string; closing: boolean; attrs: Attributes; end: number }
class ParseLimit extends Error {}

function expandMacro(value?: string): string | undefined {
  return value?.trim().replace(CLAN_MACRO, CLAN)
}

function steamMedia(value?: string): string | undefined {
  return trustedSteamMedia(expandMacro(value)) ?? undefined
}

function restoreBrackets(value: string): string {
  return value.replace(/\\([\[\]])/g, '$1')
}

function boundedInput(value: string): string {
  const end = value.length > MAX_INPUT && /[\uD800-\uDBFF]/.test(value.charAt(MAX_INPUT - 1)) ? MAX_INPUT - 1 : MAX_INPUT
  return value.slice(0, end)
}

function attributes(source: string, name: string): Attributes {
  const values: Record<string, string> = Object.create(null) as Record<string, string>
  let shorthand: string | undefined
  let offset = 0
  const skipSpace = () => { while (offset < source.length && /\s/.test(source[offset])) offset++ }
  const readValue = () => {
    const quote = source[offset]
    if (quote === '"' || quote === "'") {
      offset++
      let result = ''
      while (offset < source.length && source[offset] !== quote) {
        if (source[offset] === '\\' && source[offset + 1] === quote) offset++
        result += source[offset++]
      }
      if (source[offset] === quote) offset++
      return result
    }
    const start = offset
    while (offset < source.length && !/\s/.test(source[offset])) offset++
    return source.slice(start, offset)
  }
  skipSpace()
  if (source[offset] === '=') {
    offset++
    skipSpace()
    if (name === 'quote' && source[offset] !== '"' && source[offset] !== "'") {
      shorthand = source.slice(offset).trim()
      offset = source.length
    } else shorthand = readValue()
  }
  while (offset < source.length) {
    skipSpace()
    if (!/[a-z]/i.test(source[offset] ?? '')) { offset++; continue }
    const start = offset++
    while (offset < source.length && /[a-z0-9_:-]/i.test(source[offset])) offset++
    const key = source.slice(start, offset).toLowerCase()
    skipSpace()
    if (source[offset] !== '=') continue
    offset++
    skipSpace()
    const value = readValue()
    if (!(key in values)) values[key] = value
  }
  return { values, shorthand }
}

/** 닫히지 않은 후보도 한 번만 소비해 반복 탐색이 입력 길이의 제곱으로 늘지 않게 한다. */
function readTag(source: string, start: number): { tag?: Tag; end: number } {
  let cursor = start + 1
  const closing = source[cursor] === '/'
  if (closing) cursor++
  const nameStart = cursor
  if (source[cursor] === '*') cursor++
  else {
    if (!/[a-z]/i.test(source[cursor] ?? '')) return { end: start + 1 }
    while (cursor < source.length && /[a-z0-9_-]/i.test(source[cursor])) cursor++
  }
  const name = source.slice(nameStart, cursor).toLowerCase()
  const restStart = cursor
  if (cursor >= source.length || !(source[cursor] === ']' || source[cursor] === '=' || source[cursor] === '/'
    || /\s/.test(source[cursor]))) return { end: start + 1 }
  let quote: string | null = null
  const stop = Math.min(source.length, start + MAX_TAG)
  while (cursor < stop) {
    const character = source[cursor]
    if (quote) {
      if (character === '\\' && source[cursor + 1] === quote) { cursor += 2; continue }
      if (character === quote) quote = null
    } else {
      if (character === '"' || character === "'") quote = character
      else if (character === '[') return { end: cursor }
      else if (character === ']') {
        const rest = source.slice(restStart, cursor)
        if (closing && rest.trim()) return { end: cursor + 1 }
        return { tag: { name, closing, attrs: attributes(rest, name), end: cursor + 1 }, end: cursor + 1 }
      }
    }
    cursor++
  }
  return { end: stop }
}

function rawEnd(source: string, start: number, name: string): { start: number; end: number } | null {
  let cursor = start
  while (cursor < source.length) {
    if (source[cursor] === '\\' && (source[cursor + 1] === '[' || source[cursor + 1] === ']')) { cursor += 2; continue }
    if (source[cursor] !== '[' || source[cursor + 1] !== '/') { cursor++; continue }
    const candidate = readTag(source, cursor)
    if (candidate.tag?.closing && candidate.tag.name === name) return { start: cursor, end: candidate.end }
    cursor = Math.max(cursor + 1, candidate.end)
  }
  return null
}

function intermediate(source: string): Intermediate[] {
  const root: Element = { kind: 'element', name: '', attrs: { values: {} }, children: [], closed: true }
  const stack: Element[] = [root]
  let count = 0
  let cursor = 0
  let text = ''
  const add = (node: Intermediate) => {
    if (++count > MAX_NODES) throw new ParseLimit()
    stack[stack.length - 1].children.push(node)
  }
  const flush = () => { if (text) { add({ kind: 'text', text }); text = '' } }
  const closeAbove = (index: number) => {
    while (stack.length - 1 > index) {
      const element = stack.pop()!
      if (element.name === 'li') element.closed = true
    }
  }
  while (cursor < source.length) {
    if (source[cursor] === '\\' && (source[cursor + 1] === '[' || source[cursor + 1] === ']')) {
      text += source[cursor + 1]; cursor += 2; continue
    }
    if (source[cursor] !== '[') { text += source[cursor++]; continue }
    const candidate = readTag(source, cursor)
    if (!candidate.tag) { text += source.slice(cursor, candidate.end); cursor = candidate.end; continue }
    flush()
    const tag = candidate.tag
    cursor = tag.end
    const name = tag.name === '*' ? 'li' : tag.name
    if (tag.closing) {
      let index = stack.length - 1
      while (index > 0 && stack[index].name !== name) index--
      if (index > 0) {
        closeAbove(index)
        stack.pop()!.closed = true
      }
      continue
    }
    if (name === 'li') {
      let list = stack.length - 1
      while (list > 0 && stack[list].name !== 'list' && stack[list].name !== 'olist') list--
      if (list > 0) closeAbove(list)
    }
    const element: Element = { kind: 'element', name, attrs: tag.attrs, children: [], closed: false }
    if (['hr', 'br', 'video'].includes(name) || (name === 'img' && Boolean(steamMedia(tag.attrs.values.src) || steamMedia(tag.attrs.shorthand)))
      || (name === 'previewyoutube' && Boolean(tag.attrs.shorthand || tag.attrs.values.id))) {
      element.closed = true
      add(element)
      continue
    }
    if (['noparse', 'code', 'img', 'youtube', 'previewyoutube'].includes(name)) {
      if (stack.length > MAX_DEPTH) throw new ParseLimit()
      const closing = rawEnd(source, cursor, tag.name)
      element.literal = true
      element.closed = Boolean(closing)
      element.children.push({ kind: 'text', text: restoreBrackets(source.slice(cursor, closing?.start ?? source.length)), literal: true })
      add(element)
      cursor = closing?.end ?? source.length
      continue
    }
    if (stack.length > MAX_DEPTH) throw new ParseLimit()
    add(element)
    stack.push(element)
  }
  flush()
  // 구형 Steam 목록의 마지막 항목은 목록 닫기 태그 없이도 일반 텍스트로 안전하게 남긴다.
  return root.children
}

function visible(nodes: BbNode[]): boolean {
  return nodes.some(node => node.type === 'text' ? Boolean(node.text.trim()) : node.type !== 'br')
}

function plainOf(nodes: Intermediate[]): string {
  return nodes.map(node => node.kind === 'text' ? node.text : plainOf(node.children)).join('')
}

function imagesIn(nodes: BbNode[]): ImageNode[] {
  const images: ImageNode[] = []
  for (const node of nodes) {
    if (node.type === 'image') images.push(node)
    else if (node.type === 'carousel') images.push(...node.images)
    else if ('children' in node) images.push(...imagesIn(node.children))
    else if (node.type === 'list') for (const item of node.items) images.push(...imagesIn(item))
    else if (node.type === 'table') for (const row of node.rows) for (const cell of row.cells) images.push(...imagesIn(cell))
  }
  return images
}

export function parseSteamBbcode(bbcode: string): BbNode[] {
  if (typeof bbcode !== 'string' || !bbcode) return []
  const fallback = (): BbNode[] => [{ type: 'text', text: restoreBrackets(boundedInput(bbcode)) }]
  if (bbcode.length > MAX_INPUT) return fallback()
  try {
    const tree = intermediate(bbcode)
    let count = 0
    const node = <T extends BbNode>(value: T): T => {
      if (++count > MAX_NODES) throw new ParseLimit()
      return value
    }
    const textNodes = (text: string, literal = false): BbNode[] => {
      if (!text) return []
      if (literal) return [node({ type: 'text', text })]
      const result: BbNode[] = []
      const lines = text.replace(/\r\n?/g, '\n').split('\n')
      lines.forEach((line, index) => {
        if (index > 0) result.push(node({ type: 'br' }))
        if (line) result.push(node({ type: 'text', text: line }))
      })
      return result
    }
    const walk = (elements: Intermediate[]): BbNode[] => elements.flatMap(convert)
    const convert = (element: Intermediate): BbNode[] => {
      if (element.kind === 'text') return textNodes(element.text, element.literal)
      const { name, attrs } = element
      if (name === 'noparse') return textNodes(plainOf(element.children))
      if (name === 'img' && element.closed) {
        const src = steamMedia(attrs.values.src) || steamMedia(attrs.shorthand) || steamMedia(plainOf(element.children))
        return src ? [node({ type: 'image', src, ...(attrs.values.alt ? { alt: attrs.values.alt } : {}) })] : []
      }
      if ((name === 'youtube' || name === 'previewyoutube') && element.closed) {
        const videoId = parseYoutubeId(attrs.shorthand || attrs.values.id || plainOf(element.children))
        return videoId ? [node({ type: 'youtube', videoId })] : []
      }
      if (name === 'video') {
        const mp4 = steamMedia(attrs.values.mp4)
        const webm = steamMedia(attrs.values.webm)
        const poster = steamMedia(attrs.values.poster)
        return mp4 || webm ? [node({ type: 'video', ...(mp4 ? { mp4 } : {}), ...(webm ? { webm } : {}), ...(poster ? { poster } : {}) })] : []
      }
      if (name === 'br') return [node({ type: 'br' })]
      if (name === 'hr') return [node({ type: 'hr' })]
      if (!element.closed) return walk(element.children)
      if (name === 'list' || name === 'olist') {
        const items: BbNode[][] = []
        let pending: BbNode[] = []
        const flush = () => { if (visible(pending)) items.push(pending); pending = [] }
        for (const child of element.children) {
          if (child.kind === 'element' && child.name === 'li') {
            flush()
            const item = walk(child.children)
            if (visible(item)) items.push(item)
          } else pending.push(...walk([child]))
        }
        flush()
        return items.length ? [node({ type: 'list', ordered: name === 'olist', items })] : []
      }
      if (name === 'table') {
        const sourceRows: { header: boolean; cells: Intermediate[][] }[] = []
        for (const row of element.children) {
          if (row.kind === 'text' && !row.text.trim()) continue
          if (row.kind !== 'element' || row.name !== 'tr') return walk(element.children)
          const cells: Intermediate[][] = []
          let header = true
          for (const cell of row.children) {
            if (cell.kind === 'text' && !cell.text.trim()) continue
            if (cell.kind !== 'element' || !['td', 'th'].includes(cell.name)) return walk(element.children)
            header = header && cell.name === 'th'
            cells.push(cell.children)
          }
          if (cells.length) sourceRows.push({ header, cells })
        }
        const rows = sourceRows.map(row => ({ header: row.header, cells: row.cells.map(walk) }))
        return rows.length ? [node({ type: 'table', rows })] : walk(element.children)
      }
      const children = walk(element.children)
      if (/^h[1-6]$/.test(name)) return [node({ type: 'heading', level: Number(name[1]) as 1 | 2 | 3 | 4 | 5 | 6, children })]
      if (name === 'p') {
        if (!visible(children)) return []
        const align = attrs.values.align?.toLowerCase()
        return [node({ type: 'paragraph', ...(align === 'left' || align === 'center' || align === 'right' ? { align } : {}), children })]
      }
      if (['b', 'i', 'u', 's', 'strike', 'code'].includes(name)) {
        return [node({ type: 'style', kind: (name === 'strike' ? 's' : name) as 'b' | 'i' | 'u' | 's' | 'code', children })]
      }
      if (name === 'quote') return [node({ type: 'quote', ...(attrs.shorthand ? { author: attrs.shorthand } : {}), children })]
      if (name === 'spoiler') return [node({ type: 'spoiler', children })]
      if (name === 'expand') return [node({ type: 'expand', ...(attrs.values.title ? { title: attrs.values.title } : {}), children })]
      if (name === 'callout') return [node({ type: 'callout', children })]
      if (name === 'url' || name === 'dynamiclink') {
        const href = safeHttpsOrHttpLink(attrs.values.href || attrs.shorthand || plainOf(element.children))
        return href ? [node({ type: 'link', href, children: visible(children) ? children : textNodes(href) })] : children
      }
      if (name === 'carousel') {
        const images = imagesIn(children)
        return images.length > 1 ? [node({ type: 'carousel', images })] : images
      }
      return children
    }
    return walk(tree)
  } catch {
    // 입력 제한이나 잘못된 마커는 HTML 주입 없이 텍스트로 표시한다.
    return fallback()
  }
}

export function containsSteamImage(bbcode: string, url?: string | null): boolean {
  const expected = trustedSteamMedia(url)
  return Boolean(expected && imagesIn(parseSteamBbcode(bbcode)).some(image => image.src === expected))
}

/** URL과 미디어 속성을 건드리지 않고 AST 텍스트 노드만 새 구조로 매핑한다. */
export function mapTextNodes(nodes: BbNode[], mapper: (text: string) => string): BbNode[] {
  return nodes.map(node => {
    if (node.type === 'text') return { ...node, text: mapper(node.text) }
    if ('children' in node) return { ...node, children: mapTextNodes(node.children, mapper) }
    if (node.type === 'list') return { ...node, items: node.items.map(item => mapTextNodes(item, mapper)) }
    if (node.type === 'table') return { ...node, rows: node.rows.map(row => ({ ...row, cells: row.cells.map(cell => mapTextNodes(cell, mapper)) })) }
    if (node.type === 'carousel') return { ...node, images: node.images.map(image => ({ ...image })) }
    return { ...node }
  })
}
