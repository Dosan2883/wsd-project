import { createElement, Fragment, useId, useMemo, useState } from 'react'
import type { CSSProperties, ReactNode } from 'react'
import { useLocale } from '../../shared/i18n/LocaleContext'
import Icon from '../../shared/components/Icon'
import { IconButton, IconLink } from '../../shared/components/IconAction'
import { parseSteamBbcode, parseYoutubeId, safeHttpsOrHttpLink, trustedSteamMedia } from '../../shared/steamBbcode'
import type { BbNode, ImageNode } from '../../shared/steamBbcode'

function isInline(node: BbNode): boolean {
  return node.type === 'text' || node.type === 'br'
    || (node.type === 'style' && node.kind !== 'code' && node.children.every(isInline))
    || (node.type === 'link' && node.children.every(isInline))
}

function hasInteractiveControl(node: BbNode): boolean {
  if (['link', 'spoiler', 'expand', 'carousel', 'video', 'youtube', 'table'].includes(node.type)) return true
  if ('children' in node) return node.children.some(hasInteractiveControl)
  if (node.type === 'list') return node.items.some(item => item.some(hasInteractiveControl))
  return false
}

function renderNodes(nodes: BbNode[], path: string, inLink = false): ReactNode[] {
  return nodes.map((node, index) => <Fragment key={`${path}.${index}`}>{renderNode(node, `${path}.${index}`, inLink)}</Fragment>)
}

// 잘못 중첩된 원문에서도 문단·제목·인라인 서식 안에 블록 요소를 넣지 않는다.
function wrapInlineRuns(nodes: BbNode[], tag: 'p' | 'h3' | 'h4' | 'h5' | 'h6' | 'strong' | 'em' | 'u' | 's',
  path: string, inLink: boolean, style?: CSSProperties): ReactNode[] {
  const result: ReactNode[] = []
  let run: BbNode[] = []
  let group = 0
  function flush() {
    if (!run.length) return
    const key = `${path}.run${group++}`
    result.push(createElement(tag, { key, style }, renderNodes(run, key, inLink)))
    run = []
  }
  for (let index = 0; index < nodes.length; index++) {
    const node = nodes[index]
    if (isInline(node)) run.push(node)
    else { flush(); result.push(<Fragment key={`${path}.block${index}`}>{renderNode(node, `${path}.block${index}`, inLink)}</Fragment>) }
  }
  flush()
  return result
}

function plainText(nodes: BbNode[]): string {
  return nodes.map(node => {
    if (node.type === 'text') return node.text
    if (node.type === 'br' || node.type === 'hr') return '\n'
    if ('children' in node) return plainText(node.children)
    if (node.type === 'list') return node.items.map(plainText).join('\n')
    if (node.type === 'table') return node.rows.map(row => row.cells.map(plainText).join('\t')).join('\n')
    return ''
  }).join('')
}

function BbImage({ image, label }: { image: ImageNode; label?: string }) {
  const { t } = useLocale()
  const [failed, setFailed] = useState(false)
  const src = trustedSteamMedia(image.src)
  if (!src || failed) return null
  return <figure className="bb-figure"><img src={src} alt={image.alt || label || t('bbArticleImage')} loading="lazy"
    decoding="async" referrerPolicy="no-referrer" onError={() => setFailed(true)} /></figure>
}

function BbCarousel({ images }: { images: ImageNode[] }) {
  const { t, formatNumber } = useLocale()
  const [index, setIndex] = useState(0)
  const valid = images.filter(image => trustedSteamMedia(image.src))
  if (!valid.length) return null
  if (valid.length === 1) return <BbImage key={valid[0].src} image={valid[0]} />
  const active = Math.min(index, valid.length - 1)
  const previous = () => setIndex((active + valid.length - 1) % valid.length)
  const next = () => setIndex((active + 1) % valid.length)
  return <section className="bb-carousel" aria-label={t('bbArticleImages')} aria-roledescription={t('bbImageCarousel')} tabIndex={0}
    onKeyDown={event => {
      if (event.key === 'ArrowLeft') { event.preventDefault(); previous() }
      if (event.key === 'ArrowRight') { event.preventDefault(); next() }
    }}>
    <BbImage key={valid[active].src} image={valid[active]} label={t('bbImageNumber', { number: formatNumber(active + 1) })} />
    <div className="bb-carousel-controls">
      <IconButton icon="chevronLeft" label={t('bbPreviousImage')} onClick={previous} />
      <span className="bb-carousel-count" aria-live="polite">{formatNumber(active + 1)} / {formatNumber(valid.length)}</span>
      <IconButton icon="chevronRight" label={t('bbNextImage')} onClick={next} />
    </div>
    <div className="bb-carousel-indicators" role="group" aria-label={t('bbSelectImage')}>{valid.map((image, position) =>
      <button key={`${image.src}:${position}`} type="button" aria-label={t('bbViewImage', { number: formatNumber(position + 1) })}
        aria-pressed={position === active} onClick={() => setIndex(position)}><span aria-hidden="true">●</span></button>)}</div>
  </section>
}

function BbSpoiler({ children }: { children: ReactNode }) {
  const { t } = useLocale()
  const [revealed, setRevealed] = useState(false)
  const contentId = useId()
  return <div className="bb-spoiler">
    <IconButton icon={revealed ? 'eyeOff' : 'eye'} label={t(revealed ? 'bbHideSpoiler' : 'bbShowSpoiler')}
      aria-expanded={revealed} aria-controls={contentId} onClick={() => setRevealed(value => !value)} />
    <div id={contentId}>{revealed ? <div className="bb-spoiler-content">{children}</div>
      : <span className="bb-spoiler-mask" aria-hidden="true">{t('bbSpoilerHidden')}</span>}</div>
  </div>
}

function BbVideo({ mp4, webm, poster }: { mp4?: string; webm?: string; poster?: string }) {
  const { t } = useLocale()
  const [failed, setFailed] = useState(false)
  const safeMp4 = trustedSteamMedia(mp4)
  const safeWebm = trustedSteamMedia(webm)
  const safePoster = trustedSteamMedia(poster)
  if (!safeMp4 && !safeWebm) return null
  const original = <a href={(safeMp4 || safeWebm)!} target="_blank" rel="noopener noreferrer">{t('bbViewVideoOriginal')}</a>
  return <figure className="bb-video">{failed ? <p>{t('bbVideoLoadError')} {original}</p>
    : <video controls playsInline preload="metadata" poster={safePoster || undefined} aria-label={t('bbSteamVideo')}
      onError={() => setFailed(true)}>
      {safeWebm && <source src={safeWebm} type="video/webm" onError={() => setFailed(true)} />}
      {safeMp4 && <source src={safeMp4} type="video/mp4" onError={() => setFailed(true)} />}
      {t('bbUnsupportedVideo')} {original}
    </video>}</figure>
}

function BbYoutubePreview({ videoId }: { videoId: string }) {
  const { t } = useLocale()
  const [loaded, setLoaded] = useState(false)
  const id = parseYoutubeId(videoId)
  if (!id) return null
  return <section className="bb-youtube" aria-label={t('bbYoutubeVideo')}>
    {loaded ? <iframe title={t('bbSteamYoutubeVideo')} src={`https://www.youtube-nocookie.com/embed/${id}?autoplay=1&rel=0`}
      referrerPolicy="no-referrer" sandbox="allow-scripts allow-same-origin allow-presentation"
      allow="accelerometer; autoplay; encrypted-media; gyroscope; picture-in-picture; fullscreen" allowFullScreen />
      : <button className="bb-youtube-play" type="button" aria-label={t('bbYoutubePlay')} onClick={() => setLoaded(true)}>
        <img src={`https://i.ytimg.com/vi/${id}/hqdefault.jpg`} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer"
          onError={event => { event.currentTarget.hidden = true }} />
        <span className="bb-youtube-play-symbol" aria-hidden="true"><Icon name="play" filled size={44} /></span><span className="bb-youtube-play-label">{t('bbLoadVideo')}</span>
      </button>}
    <IconLink className="bb-youtube-external" icon="external" label={t('bbViewOnYoutube')}
      href={`https://www.youtube.com/watch?v=${id}`} target="_blank" rel="noopener noreferrer" />
  </section>
}

function BbExpand({ title, children }: { title?: string; children: ReactNode }) {
  const { t } = useLocale()
  return <details className="bb-expand"><summary>{title || t('bbExpand')}</summary><div>{children}</div></details>
}

function BbTable({ children }: { children: ReactNode }) {
  const { t } = useLocale()
  return <div className="bb-table-scroll" role="region" aria-label={t('bbScrollableTable')} tabIndex={0}>
    <table aria-label={t('bbArticleTable')}><tbody>{children}</tbody></table>
  </div>
}

function renderNode(node: BbNode, path: string, inLink: boolean): ReactNode {
  switch (node.type) {
    case 'text': return node.text
    case 'br': return <br />
    case 'hr': return <hr />
    case 'heading': {
      const tag = `h${Math.min(6, Math.max(3, node.level + 2))}` as 'h3' | 'h4' | 'h5' | 'h6'
      return wrapInlineRuns(node.children, tag, path, inLink)
    }
    case 'paragraph': return wrapInlineRuns(node.children, 'p', path, inLink, node.align ? { textAlign: node.align } : undefined)
    case 'style': return node.kind === 'code' ? <pre className="bb-code"><code>{plainText(node.children)}</code></pre>
      : wrapInlineRuns(node.children, ({ b: 'strong', i: 'em', u: 'u', s: 's' } as const)[node.kind], path, inLink)
    case 'list': return node.ordered ? <ol>{node.items.map((item, index) => <li key={index}>{renderNodes(item, `${path}.li${index}`, inLink)}</li>)}</ol>
      : <ul>{node.items.map((item, index) => <li key={index}>{renderNodes(item, `${path}.li${index}`, inLink)}</li>)}</ul>
    case 'quote': return <blockquote>{node.author && <cite>{node.author}</cite>}{renderNodes(node.children, path, inLink)}</blockquote>
    case 'spoiler': return <BbSpoiler>{renderNodes(node.children, path, inLink)}</BbSpoiler>
    case 'expand': return <BbExpand title={node.title}>{renderNodes(node.children, path, inLink)}</BbExpand>
    case 'callout': return <aside className="bb-callout">{renderNodes(node.children, path, inLink)}</aside>
    case 'table': return <BbTable>{node.rows.map((row, rowIndex) => <tr key={rowIndex}>{row.cells.map((cell, cellIndex) =>
        row.header ? <th key={cellIndex} scope="col">{renderNodes(cell, `${path}.r${rowIndex}.c${cellIndex}`, inLink)}</th>
          : <td key={cellIndex}>{renderNodes(cell, `${path}.r${rowIndex}.c${cellIndex}`, inLink)}</td>)}</tr>)}</BbTable>
    case 'link': {
      const href = safeHttpsOrHttpLink(node.href)
      return href && !inLink && !node.children.some(hasInteractiveControl)
        ? <a href={href} target="_blank" rel="noopener noreferrer">{renderNodes(node.children, path, true)}</a>
        : renderNodes(node.children, path, inLink)
    }
    case 'image': return <BbImage key={node.src} image={node} />
    case 'carousel': return <BbCarousel key={node.images.map(image => image.src).join('\n')} images={node.images} />
    case 'video': return <BbVideo key={`${node.mp4}\n${node.webm}\n${node.poster}`} mp4={node.mp4} webm={node.webm} poster={node.poster} />
    case 'youtube': return <BbYoutubePreview key={node.videoId} videoId={node.videoId} />
  }
}

export default function SteamBbcodeRenderer({ bbcode, parsedNodes }: { bbcode: string; parsedNodes?: BbNode[] }) {
  const nodes = useMemo(() => parsedNodes ?? parseSteamBbcode(bbcode), [bbcode, parsedNodes])
  return <div className="article-body bb-content">{renderNodes(nodes, 'bb')}</div>
}
