import { describe, expect, test } from 'bun:test'
import { interpolate, lookup, nativeName, resolveLocale, translate } from './catalog'

describe('i18n catalog', () => {
  test('locale 解析：全部回退到简体中文', () => {
    for (const locale of ['zh-CN', 'zh_CN', 'zh-TW', 'zh-Hant-TW', 'EN-us', 'sv-SE']) expect(resolveLocale(locale)).toBe('zh-cn')
  })
  test('占位插值：全量替换、未知占位保留、数字参数', () => {
    expect(interpolate('{n} of {n} / {m}', { n: 3 })).toBe('3 of 3 / {m}')
    expect(interpolate('Connected, latency {ms} ms', { ms: 12 })).toBe('Connected, latency 12 ms')
    expect(interpolate('no params')).toBe('no params')
  })
  test('缺键回退键名，缺失语言回退简体中文', () => {
    expect(lookup('zh-cn', '__missing_key__')).toBe('__missing_key__')
    expect(translate('zh-TW', 'proxyTestSuccess', { ms: 5 })).toBe(translate('zh-CN', 'proxyTestSuccess').replaceAll('{ms}', '5'))
    expect(nativeName('zh-cn')).toBe('简体中文')
  })
})
