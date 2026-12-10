import type { ko } from './ko'

export type Locale = 'ko' | 'en'
export type MessageKey = keyof typeof ko
export type MessageParams = Record<string, string | number>
export type Translate = (key: MessageKey, params?: MessageParams) => string
