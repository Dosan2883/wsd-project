import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import SteamBbcodeRenderer from './SteamBbcodeRenderer'

const firstImage = 'https://clan.fastly.steamstatic.com/images/1/first.jpg'
const secondImage = 'https://shared.steamstatic.com/images/second.jpg'

// 노션 계획에 따라 테스트 실행과 화면 확인은 개발자가 직접 수행한다.
describe('Steam BBCode 본문 렌더링', () => {
  it('제목 계층·인라인 서식·목록·안전한 링크를 선언적 요소로 표시한다', () => {
    const view = render(<SteamBbcodeRenderer bbcode={'[h1]큰 제목[/h1][h6]작은 제목[/h6]'
      + '[p align=center][b]굵게[/b] [i]기울임[/i] [u]밑줄[/u] [strike]취소[/strike][/p]'
      + '[list][*]첫 항목[*]둘째 항목[/list][url="https://example.com/news"]공지 링크[/url]'} />)

    expect(screen.getByRole('heading', { name: '큰 제목', level: 3 })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '작은 제목', level: 6 })).toBeInTheDocument()
    expect(screen.getByText('굵게').tagName).toBe('STRONG')
    expect(screen.getByText('기울임').tagName).toBe('EM')
    expect(screen.getByText('밑줄').tagName).toBe('U')
    expect(screen.getByText('취소').tagName).toBe('S')
    expect(screen.getAllByRole('listitem')).toHaveLength(2)
    expect(screen.getByRole('link', { name: '공지 링크' })).toHaveAttribute('rel', 'noopener noreferrer')
    expect(view.container.querySelector('p')).toHaveStyle({ textAlign: 'center' })
  })

  it('HTML 문자열과 악성 주소를 실행 가능한 DOM으로 만들지 않는다', () => {
    const view = render(<SteamBbcodeRenderer bbcode={'<script>alert(1)</script><svg onload=alert(1)></svg>'
      + '[url=javascript:alert(1)]위험 링크[/url][url=data:text/html,bad]데이터 링크[/url]'
      + '[img]https://steamstatic.com.evil.example/fake.jpg[/img]'
      + '[img]https://user:password@clan.fastly.steamstatic.com/private.jpg[/img]'
      + '[previewyoutube="bad/../../id"][/previewyoutube]'} />)

    expect(view.container.querySelector('script, svg, iframe')).toBeNull()
    expect(screen.getByText(/위험 링크/)).toBeInTheDocument()
    expect(view.container.querySelector('a, img')).toBeNull()
  })

  it('Steam 이미지에 지연 로드·참조자 보호를 적용하고 실패하면 제거한다', () => {
    const view = render(<SteamBbcodeRenderer bbcode={`[img src="${firstImage}" width=999999 alt="업데이트 화면"][/img]`} />)
    const image = screen.getByRole('img')
    expect(image).toHaveAttribute('src', firstImage)
    expect(image).toHaveAttribute('loading', 'lazy')
    expect(image).toHaveAttribute('decoding', 'async')
    expect(image).toHaveAttribute('referrerpolicy', 'no-referrer')
    expect(image).not.toHaveAttribute('width')
    fireEvent.error(image)
    expect(view.container.querySelector('img')).toBeNull()
  })

  it('캐러셀은 버튼·표시자·방향키로 이동하고 한 장은 단일 이미지로 표시한다', async () => {
    const view = render(<SteamBbcodeRenderer bbcode={`[carousel][img]${firstImage}[/img][img]${secondImage}[/img][/carousel]`} />)
    const actor = userEvent.setup()
    expect(screen.getByRole('img')).toHaveAttribute('src', firstImage)
    await actor.click(screen.getByRole('button', { name: '다음 이미지' }))
    expect(screen.getByRole('img')).toHaveAttribute('src', secondImage)
    expect(screen.getByText('2 / 2')).toBeInTheDocument()
    fireEvent.keyDown(screen.getByRole('region', { name: '공지 이미지 모음' }), { key: 'ArrowLeft' })
    expect(screen.getByRole('img')).toHaveAttribute('src', firstImage)
    await actor.click(screen.getByRole('button', { name: '2번째 이미지 보기' }))
    expect(screen.getByRole('button', { name: '2번째 이미지 보기' })).toHaveAttribute('aria-pressed', 'true')

    view.rerender(<SteamBbcodeRenderer bbcode={`[carousel][img]${firstImage}[/img][/carousel]`} />)
    expect(screen.getByRole('img')).toHaveAttribute('src', firstImage)
    expect(screen.queryByRole('button', { name: '다음 이미지' })).not.toBeInTheDocument()
  })

  it('스포일러를 명시적으로 펼치고 원문 접기와 인용 작성자를 표시한다', async () => {
    const view = render(<SteamBbcodeRenderer bbcode={'[quote=개발팀]인용 내용[/quote][spoiler]숨겨진 이야기[/spoiler]'
      + '[expand type=details title="변경 사항"]세부 변경 사항[/expand]'} />)
    expect(view.container.querySelector('blockquote cite')).toHaveTextContent('개발팀')
    expect(screen.queryByText('숨겨진 이야기')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: '스포일러 보기' }))
    expect(screen.getByText('숨겨진 이야기')).toBeVisible()
    expect(screen.getByRole('button', { name: '스포일러 숨기기' })).toHaveAttribute('aria-expanded', 'true')
    await userEvent.click(screen.getByRole('button', { name: '스포일러 숨기기' }))
    expect(screen.queryByText('숨겨진 이야기')).not.toBeInTheDocument()
    expect(view.container.querySelector('details summary')).toHaveTextContent('변경 사항')
  })

  it('Steam 동영상은 검증된 소스만 사용하고 원문의 자동재생 속성을 무시한다', () => {
    const video = 'https://video.steamstatic.com/clip.webm'
    const view = render(<SteamBbcodeRenderer bbcode={`[video webm="${video}" mp4="https://evil.example/clip.mp4" poster="${firstImage}" autoplay=true controls=false][/video]`} />)
    const element = view.container.querySelector('video')!
    expect(element).toHaveAttribute('controls')
    expect(element).toHaveAttribute('playsinline')
    expect(element).toHaveAttribute('preload', 'metadata')
    expect(element).toHaveAttribute('poster', firstImage)
    expect(element).not.toHaveAttribute('autoplay')
    expect(element.querySelectorAll('source')).toHaveLength(1)
    expect(element.querySelector('source')).toHaveAttribute('src', video)
    fireEvent.error(element)
    expect(screen.getByRole('link', { name: '동영상 원본 보기 ↗' })).toHaveAttribute('href', video)
  })

  it('YouTube는 클릭 전 iframe을 만들지 않고 클릭 후 개인정보 보호 주소로 불러온다', async () => {
    const view = render(<SteamBbcodeRenderer bbcode={'[previewyoutube="dQw4w9WgXcQ;full"][/previewyoutube]'} />)
    expect(view.container.querySelector('iframe')).toBeNull()
    expect(view.container.querySelector('img')).toHaveAttribute('src', 'https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg')
    await userEvent.click(screen.getByRole('button', { name: 'YouTube 동영상 재생' }))
    const frame = screen.getByTitle('Steam 공지 YouTube 동영상')
    expect(frame).toHaveAttribute('src', 'https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?autoplay=1&rel=0')
    expect(frame).toHaveAttribute('referrerpolicy', 'no-referrer')
    expect(frame).toHaveAttribute('sandbox', 'allow-scripts allow-same-origin allow-presentation')
    expect(screen.getByRole('link', { name: 'YouTube에서 보기 ↗' })).toHaveAttribute('rel', 'noopener noreferrer')
  })

  it('표는 헤더와 셀을 유지하며 가로 스크롤 영역에 둔다', () => {
    render(<SteamBbcodeRenderer bbcode={'[table][tr][th]항목[/th][th]변경[/th][/tr][tr][td]성능[/td][td]개선[/td][/tr][/table]'} />)
    expect(screen.getByRole('table', { name: '공지 표' })).toBeInTheDocument()
    expect(screen.getAllByRole('columnheader')).toHaveLength(2)
    expect(screen.getAllByRole('cell')).toHaveLength(2)
    expect(screen.getByRole('region', { name: '공지 표 가로 스크롤' })).toHaveAttribute('tabindex', '0')
  })

  it('미디어 제어와 스포일러 버튼을 링크 안에 중첩하지 않고 단일 이미지 링크는 유지한다', () => {
    const view = render(<SteamBbcodeRenderer bbcode={`[url=https://example.com/carousel][carousel][img]${firstImage}[/img][img]${secondImage}[/img][/carousel][/url]`
      + '[url=https://example.com/youtube][youtube]dQw4w9WgXcQ[/youtube][/url]'
      + '[url=https://example.com/spoiler][spoiler]숨긴 내용[/spoiler][/url]'
      + `[url=https://example.com/image][img]${firstImage}[/img][/url]`} />)
    expect(view.container.querySelector('a button, a a, a video, a [tabindex]')).toBeNull()
    expect(view.container.querySelector('a[href="https://example.com/carousel"]')).toBeNull()
    expect(view.container.querySelector('a[href="https://example.com/image"] figure img')).toHaveAttribute('src', firstImage)
  })

  it('코드·이스케이프는 리터럴로 표시하고 잘못 중첩된 블록은 문단 밖으로 분리한다', () => {
    const view = render(<SteamBbcodeRenderer bbcode={`[code][b]<script>코드</script>[/b][/code]\\[ ANIMATION ][p]문단[img]${firstImage}[/img]이어지는 글[/p]`} />)
    expect(view.container.querySelector('pre code')).toHaveTextContent('[b]<script>코드</script>[/b]')
    expect(view.container.querySelector('script')).toBeNull()
    expect(view.container.querySelector('p figure')).toBeNull()
    expect(screen.getByText(/\[ ANIMATION \]/)).toBeInTheDocument()
  })
})
