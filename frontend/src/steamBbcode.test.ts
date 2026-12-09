import { describe, expect, it } from 'vitest'
import {
  containsSteamImage, mapTextNodes, parseSteamBbcode, parseYoutubeId, safeHttpsOrHttpLink, trustedSteamMedia,
} from './steamBbcode'
import type { BbNode } from './steamBbcode'

const image = 'https://clan.fastly.steamstatic.com/images/35190511/first.png'
const secondImage = 'https://clan.fastly.steamstatic.com/images/35190511/second.jpg'
const text = (value: string): BbNode => ({ type: 'text', text: value })

// 계획의 AI 검증 금지 조건에 따라 실행과 결과 판정은 개발자가 직접 수행한다.
describe('Steam BBCode AST 파서', () => {
  it('제목 계층과 문단 정렬 및 중첩 인라인 서식을 구분한다', () => {
    const nodes = parseSteamBbcode('[h2]업데이트[/h2][p align=center][b]굵게 [i]기울임[/i][/b] [u]밑줄[/u][strike]취소[/strike][/p][hr]')
    expect(nodes).toEqual([
      { type: 'heading', level: 2, children: [text('업데이트')] },
      { type: 'paragraph', align: 'center', children: [
        { type: 'style', kind: 'b', children: [text('굵게 '), { type: 'style', kind: 'i', children: [text('기울임')] }] },
        text(' '), { type: 'style', kind: 'u', children: [text('밑줄')] }, { type: 'style', kind: 's', children: [text('취소')] },
      ] },
      { type: 'hr' },
    ])
  })

  it('CS2의 이스케이프된 대괄호 제목을 태그로 해석하지 않는다', () => {
    expect(parseSteamBbcode('[p]\\[ ANIMATION \\][/p][p]\\[b\\]문자 그대로\\[/b\\][/p]')).toEqual([
      { type: 'paragraph', children: [text('[ ANIMATION ]')] },
      { type: 'paragraph', children: [text('[b]문자 그대로[/b]')] },
    ])
    expect(parseSteamBbcode('[ ANIMATION ]')).toEqual([text('[ ANIMATION ]')])
  })

  it('닫기 생략 목록과 중첩 목록 및 명시적인 li 항목을 처리한다', () => {
    expect(parseSteamBbcode('[list][*]첫 항목[list][*]안쪽[/*][/list][*]둘째 항목[/*][/list][olist][li]하나[/li][li]둘[/li][/olist]')).toEqual([
      { type: 'list', ordered: false, items: [
        [text('첫 항목'), { type: 'list', ordered: false, items: [[text('안쪽')]] }], [text('둘째 항목')],
      ] },
      { type: 'list', ordered: true, items: [[text('하나')], [text('둘')]] },
    ])
  })

  it('code와 noparse 내부의 BBCode와 HTML은 텍스트로 유지한다', () => {
    const code = '<b>원문 HTML</b> [b]원문 BBCode[/b]\n\\[/code\\]'
    expect(parseSteamBbcode(`[code]${code}[/code][noparse][img]${image}[/img][/noparse]`)).toEqual([
      { type: 'style', kind: 'code', children: [text('<b>원문 HTML</b> [b]원문 BBCode[/b]\n[/code]')] },
      text(`[img]${image}[/img]`),
    ])
  })

  it.each([
    ['[url=https://example.com/a?q=1&b=2]링크[/url]', 'https://example.com/a?q=1&b=2', '링크'],
    ['[url="https://example.com/path"]링크[/url]', 'https://example.com/path', '링크'],
    ["[url href='http://example.com/path']링크[/url]", 'http://example.com/path', '링크'],
    ['[url]https://example.com/path[/url]', 'https://example.com/path', 'https://example.com/path'],
    ['[dynamiclink href="https://www.twitch.tv/larianstudios"][/dynamiclink]', 'https://www.twitch.tv/larianstudios', 'https://www.twitch.tv/larianstudios'],
  ])('링크의 속성 표기법을 지원한다: %s', (source, href, label) => {
    expect(parseSteamBbcode(source)).toEqual([{ type: 'link', href, children: [text(label)] }])
  })

  it.each(['javascript:alert(1)', 'data:text/html,hello', 'https://user:password@example.com/', 'https://example.com/\npath'])('위험 링크를 평문으로 남긴다: %s', href => {
    expect(safeHttpsOrHttpLink(href)).toBeNull()
    expect(parseSteamBbcode(`[url="${href}"]남아야 하는 내용[/url]`)).toEqual([text('남아야 하는 내용')])
  })

  it('이미지 매크로와 속성을 처리하되 허용 Steam 이미지 주소만 남긴다', () => {
    expect(parseSteamBbcode(`[img src="{STEAM_CLAN_LOC_IMAGE}/35190511/first.png" width=300 onerror="alert(1)"][/img][img]${secondImage}[/img][img src="https://evil.example/x.png"][/img]`)).toEqual([
      { type: 'image', src: image }, { type: 'image', src: secondImage },
    ])
    expect(trustedSteamMedia('https://steamstatic.com.example.org/x.png')).toBeNull()
    expect(trustedSteamMedia('https://steamstatic.com@evil.example/x.png')).toBeNull()
    expect(trustedSteamMedia('https://cdn.steamstatic.com:8443/x.png')).toBeNull()
    expect(trustedSteamMedia('http://cdn.steamstatic.com/x.png')).toBeNull()
    expect(trustedSteamMedia('https://images.igdb.com/x.png')).toBeNull()
    expect(trustedSteamMedia('https://STEAMCDN-A.AKAMAIHD.NET/x.png')).toBe('https://steamcdn-a.akamaihd.net/x.png')
    expect(trustedSteamMedia('https://shared.steamusercontent.com/x.png')).toBe('https://shared.steamusercontent.com/x.png')
  })

  it('Steam 동영상은 유효 소스와 포스터만 전달하며 자동재생 속성을 버린다', () => {
    const mp4 = 'https://clan.fastly.steamstatic.com/images/3381077/trailer.mp4'
    const webm = 'https://clan.fastly.steamstatic.com/images/3381077/trailer.webm'
    expect(parseSteamBbcode(`[video mp4="${mp4}" webm='${webm}' poster=${image} autoplay="true" controls="false"][/video]`)).toEqual([
      { type: 'video', mp4, webm, poster: image },
    ])
    expect(parseSteamBbcode(`[video mp4="https://evil.example/trailer.mp4" poster="${image}"][/video]`)).toEqual([])
  })

  it('구형 이미지 치수 표기와 URL 단축형을 지원하고 잘못된 후보는 본문 주소로 대체한다', () => {
    expect(parseSteamBbcode(`[img=450x250]${image}[/img]`)).toEqual([{ type: 'image', src: image }])
    expect(parseSteamBbcode(`[img="${image}"][/img]`)).toEqual([{ type: 'image', src: image }])
    expect(parseSteamBbcode(`[img=javascript:alert(1)]${image}[/img]`)).toEqual([{ type: 'image', src: image }])
    expect(parseSteamBbcode(`[img src="https://evil.example/a.png"]${image}[/img]`)).toEqual([{ type: 'image', src: image }])
    expect(parseSteamBbcode('[img=450x250]https://evil.example/a.png[/img]')).toEqual([])
    expect(parseSteamBbcode('[img=javascript:alert(1)][/img]')).toEqual([])
  })

  it('유튜브 프리뷰는 정확한 11자리 ID만 허용한다', () => {
    expect(parseSteamBbcode('[previewyoutube="WJ_sB2qlkTs;full"][/previewyoutube][youtube]CwCyTt8fSAU[/youtube]')).toEqual([
      { type: 'youtube', videoId: 'WJ_sB2qlkTs' }, { type: 'youtube', videoId: 'CwCyTt8fSAU' },
    ])
    for (const invalid of ['bad/../../id', 'https://www.youtube.com/watch?v=WJ_sB2qlkTs', 'short', 'WJ_sB2qlkTs?autoplay=1']) {
      expect(parseYoutubeId(invalid)).toBeNull()
      expect(parseSteamBbcode(`[previewyoutube="${invalid}"][/previewyoutube]`)).toEqual([])
    }
  })

  it('캐러셀은 유효 이미지 수에 따라 슬라이더·한 장·빈 출력으로 구분한다', () => {
    const first = { type: 'image', src: image }
    const second = { type: 'image', src: secondImage }
    expect(parseSteamBbcode(`[carousel][p][img src="${image}"][/img][/p][img]${secondImage}[/img][/carousel]`)).toEqual([
      { type: 'carousel', images: [first, second] },
    ])
    expect(parseSteamBbcode(`[carousel][img]${image}[/img][/carousel]`)).toEqual([first])
    expect(parseSteamBbcode('[carousel][img]https://evil.example/a.png[/img][/carousel]')).toEqual([])
  })

  it('인용·접기·스포일러와 강조 박스를 구분한다', () => {
    expect(parseSteamBbcode('[quote=Steam 개발팀]인용[/quote][expand type=details title="자세히 보기"]내용[/expand][spoiler]비밀[/spoiler][callout]안내[/callout]')).toEqual([
      { type: 'quote', author: 'Steam 개발팀', children: [text('인용')] },
      { type: 'expand', title: '자세히 보기', children: [text('내용')] },
      { type: 'spoiler', children: [text('비밀')] }, { type: 'callout', children: [text('안내')] },
    ])
  })

  it('표의 행·제목 셀·일반 셀과 셀 안의 서식을 보존한다', () => {
    expect(parseSteamBbcode('[table][tr][th]항목[/th][th]값[/th][/tr][tr][td][b]변경[/b][/td][td]10[/td][/tr][/table]')).toEqual([
      { type: 'table', rows: [
        { header: true, cells: [[text('항목')], [text('값')]] },
        { header: false, cells: [[{ type: 'style', kind: 'b', children: [text('변경')] }], [text('10')]] },
      ] },
    ])
    expect(parseSteamBbcode('[table]빠뜨리면 안 되는 텍스트[/table]')).toEqual([text('빠뜨리면 안 되는 텍스트')])
  })

  it('잘못된 닫기·미닫힘·미지원 태그는 내용 손실이나 예외 없이 처리한다', () => {
    expect(parseSteamBbcode('[b]첫[i]둘[/b]셋[/i][future foo=bar]보존[/future]')).toEqual([
      { type: 'style', kind: 'b', children: [text('첫'), text('둘')] }, text('셋'), text('보존'),
    ])
    expect(parseSteamBbcode('[p]문단 [b]닫힘 없음')).toEqual([text('문단 '), text('닫힘 없음')])
    expect(parseSteamBbcode('[p][/p][p] \n [/p][p]내용[/p]')).toEqual([{ type: 'paragraph', children: [text('내용')] }])
  })

  it('원시 HTML과 속성 안의 닫는 대괄호를 HTML로 해석하지 않는다', () => {
    expect(parseSteamBbcode('<script>alert(1)</script><img src=x onerror=alert(1)>')).toEqual([
      text('<script>alert(1)</script><img src=x onerror=alert(1)>'),
    ])
    expect(parseSteamBbcode('[expand title="문자 ] 그대로"]내용[/expand]')).toEqual([
      { type: 'expand', title: '문자 ] 그대로', children: [text('내용')] },
    ])
  })

  it('중첩·노드·입력 상한을 넘으면 유니코드 경계를 지킨 텍스트로 폴백한다', () => {
    const tooDeep = '[b]'.repeat(17) + '내용' + '[/b]'.repeat(17)
    expect(parseSteamBbcode(tooDeep)).toEqual([text(tooDeep)])
    const tooMany = '[hr]'.repeat(5001)
    expect(parseSteamBbcode(tooMany)).toEqual([text(tooMany)])
    expect(parseSteamBbcode('[hr]'.repeat(5000))).toHaveLength(5000)
    const tooLong = 'a'.repeat(199999) + '🙂'
    expect(parseSteamBbcode(tooLong)).toEqual([text('a'.repeat(199999))])
  })

  it('정상 중첩 목록은 불필요한 중복 노드를 만들지 않는다', () => {
    let source = '안쪽 내용'
    for (let depth = 0; depth < 6; depth++) source = `[list][*]${source}[/*][/list]`
    let nodes = parseSteamBbcode(source)
    for (let depth = 0; depth < 6; depth++) {
      expect(nodes[0].type).toBe('list')
      const item = nodes[0]
      if (item.type !== 'list') throw new Error('목록이 평문으로 바뀌었습니다.')
      nodes = item.items[0]
    }
    expect(nodes).toEqual([text('안쪽 내용')])
  })

  it('실제 BG3 공지의 문단·이미지·유튜브·동적 링크 패턴을 함께 처리한다', () => {
    const source = '[p][b]Baldur’s Gate 3 turns two[/b][/p][p][/p][h2]Larian Streams[/h2]'
      + '[p][img src="{STEAM_CLAN_IMAGE}/35190511/first.png"][/img][/p]'
      + '[previewyoutube="WJ_sB2qlkTs;full"][/previewyoutube]'
      + '[p][dynamiclink href="https://www.twitch.tv/larianstudios"][/dynamiclink][/p]'
    const nodes = parseSteamBbcode(source)
    expect(nodes).toHaveLength(5)
    expect(nodes[2]).toEqual({ type: 'paragraph', children: [{ type: 'image', src: image }] })
    expect(nodes[3]).toEqual({ type: 'youtube', videoId: 'WJ_sB2qlkTs' })
    expect(containsSteamImage(source, image)).toBe(true)
  })

  it('대표 이미지 중복 검사는 유효 본문·캐러셀 이미지만 포함한다', () => {
    expect(containsSteamImage(`[carousel][img]${image}[/img][img]${secondImage}[/img][/carousel]`, secondImage)).toBe(true)
    expect(containsSteamImage(`[video mp4="https://clan.fastly.steamstatic.com/a.mp4" poster="${image}"][/video]`, image)).toBe(false)
    expect(containsSteamImage('[img]https://evil.example/a.png[/img]', 'https://evil.example/a.png')).toBe(false)
    expect(containsSteamImage(`[noparse][img]${image}[/img][/noparse]`, image)).toBe(false)
  })

  it('텍스트 노드 매핑은 원본 AST와 링크·미디어 주소를 변경하지 않는다', () => {
    const nodes = parseSteamBbcode(`[list][*][url=https://example.com/]링크[/url][img]${image}[/img][/list]`)
    const mapped = mapTextNodes(nodes, value => `번역 ${value}`)
    expect(mapped).toEqual([{ type: 'list', ordered: false, items: [[
      { type: 'link', href: 'https://example.com/', children: [text('번역 링크')] }, { type: 'image', src: image },
    ]] }])
    expect(nodes).toEqual([{ type: 'list', ordered: false, items: [[
      { type: 'link', href: 'https://example.com/', children: [text('링크')] }, { type: 'image', src: image },
    ]] }])
  })
})
