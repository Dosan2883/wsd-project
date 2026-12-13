import type { AnchorHTMLAttributes, ButtonHTMLAttributes } from 'react'
import Icon from './Icon'
import type { IconName } from './Icon'

type Visual = {
  icon: IconName
  /** 접근 가능한 이름. showLabel이 없으면 화면에서는 숨기고 툴팁으로 보여준다. */
  label: string
  showLabel?: boolean
  /** 텍스트 뒤에 아이콘을 둔다(→, ↗ 같은 이동 표시용). */
  trailing?: boolean
  filled?: boolean
  busy?: boolean
}

function classes(base: string | undefined, showLabel?: boolean) {
  return [base, showLabel ? 'with-icon' : 'icon-only'].filter(Boolean).join(' ')
}

function Content({ icon, label, showLabel, trailing, filled, busy }: Visual) {
  const symbol = <Icon name={busy ? 'spinner' : icon} filled={filled && !busy} />
  const text = <span className={showLabel ? 'icon-label' : 'sr-only'}>{label}</span>
  return trailing ? <>{text}{symbol}</> : <>{symbol}{text}</>
}

export function IconButton({ icon, label, showLabel, trailing, filled, busy, className = 'filter-button', type = 'button', title, ...rest }:
  Visual & ButtonHTMLAttributes<HTMLButtonElement>) {
  return <button type={type} className={classes(className, showLabel)} title={title ?? (showLabel ? undefined : label)} {...rest}>
    <Content icon={icon} label={label} showLabel={showLabel} trailing={trailing} filled={filled} busy={busy} />
  </button>
}

export function IconLink({ icon, label, showLabel, trailing, filled, busy, className = 'text-button', title, ...rest }:
  Visual & AnchorHTMLAttributes<HTMLAnchorElement>) {
  return <a className={classes(className, showLabel)} title={title ?? (showLabel ? undefined : label)} {...rest}>
    <Content icon={icon} label={label} showLabel={showLabel} trailing={trailing} filled={filled} busy={busy} />
  </a>
}

/** 여러 수치를 한 문장 대신 항목별 칸으로 나눠 보여준다. */
export function StatList({ items }: { items: { label: string; value: string }[] }) {
  return <dl className="stat-list">
    {items.map(item => <div key={item.label}><dt>{item.label}</dt><dd>{item.value}</dd></div>)}
  </dl>
}
