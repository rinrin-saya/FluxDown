// 翻译目录：与 GPUI（crates/i18n）同一份 assets/i18n/*.json，语义逐条镜像：
// locale 精确匹配 → 主语言匹配 → 简体中文键级回退（空值同缺键）→ 键名；`{name}` 占位插值。
// 语言表构建期固定为 zh-CN（virtual:i18n-tables）。

import TABLES from 'virtual:i18n-tables'

export type Params = Readonly<Record<string, string | number>>

/** 最终回退语言（与 Rust `FALLBACK_LOCALE` 一致）。 */
export const FALLBACK_LOCALE = 'zh-cn'

function normalizeLocale(locale: string): string {
  return locale.trim().toLowerCase().replaceAll('_', '-')
}

function localeRank(locale: string): number {
  return locale === FALLBACK_LOCALE ? 0 : 1
}

/** 可用 locale：仅 `zh-cn`（与 Rust 一致）。 */
export const AVAILABLE_LOCALES: readonly string[] = [FALLBACK_LOCALE]

/** 把系统/用户 locale 解析为实际可用代码。 */
export function resolveLocale(_locale: string): string {
  return FALLBACK_LOCALE
}

/** 语言文件声明的自称；缺失回退 locale 代码。 */
export function nativeName(locale: string): string {
  const value = TABLES[normalizeLocale(locale)]?.languageNativeName
  return value ? value : locale
}

/** 查表；空值/缺键回退简体中文，再回退键名。 */
export function lookup(locale: string, key: string): string {
  const own = TABLES[normalizeLocale(locale)]?.[key]
  if (own) return own
  const fallback = TABLES[FALLBACK_LOCALE]?.[key]
  return fallback ? fallback : key
}

/** `{name}` 占位插值：按参数顺序逐个全量替换（同 Rust `text_with`）。 */
export function interpolate(template: string, params?: Params): string {
  if (!params) return template
  let value = template
  for (const [name, replacement] of Object.entries(params)) {
    value = value.replaceAll(`{${name}}`, String(replacement))
  }
  return value
}

export function translate(locale: string, key: string, params?: Params): string {
  return interpolate(lookup(resolveLocale(locale), key), params)
}
