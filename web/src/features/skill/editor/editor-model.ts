import type { components } from '@/api/generated/schema'

export type Manifest = components['schemas']['SkillEditManifest']
export type EditRequest = components['schemas']['SkillEditRequest']
export type EditResult = components['schemas']['SkillEditResult']
export type Content = { text: string; eol: string; bom: boolean } | { binary: string }
export type Draft = Map<string, Content | null>
export const rootDocument = 'SKILL.md'

export function validPath(path: string) {
  return path.length <= 500 && path === path.trim() && !/[\\:]/.test(path)
    && path.split('/').every(part => part && !/[. ]$/.test(part)
      && !Array.from(part).some(c => c.charCodeAt(0) < 32 || c.charCodeAt(0) === 127))
}

export function validVersion(current: string, next: string) {
  if (!/^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$/.test(next) || current.toLowerCase() === next.toLowerCase()) return false
  const numeric = /^v?\d+(\.\d+)*$/i
  if (!numeric.test(current) || !numeric.test(next)) return true
  const parts = (v: string) => v.replace(/^v/i, '').split('.').map(BigInt)
  const a = parts(current)
  const b = parts(next)
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const diff = (b[i] ?? BigInt(0)) - (a[i] ?? BigInt(0))
    if (diff) return diff > BigInt(0)
  }
  return false
}

export function nextVersion(version: string) {
  return /^v?\d+(\.\d+)*$/i.test(version)
    ? version.replace(/\d+$/, n => String(BigInt(n) + BigInt(1)))
    : version + '.1'
}

export function toBase64(bytes: Uint8Array) {
  let raw = ''
  for (let i = 0; i < bytes.length; i += 8192) raw += String.fromCharCode(...bytes.subarray(i, i + 8192))
  return btoa(raw)
}

export function decode(base64: string): Content {
  const bytes = Uint8Array.from(atob(base64), c => c.charCodeAt(0))
  const binary = { binary: base64 }
  if (bytes.includes(0)) return binary
  try {
    const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
    const bom = bytes[0] === 239 && bytes[1] === 187 && bytes[2] === 191
    const eol = text.includes('\r\n') ? '\r\n' : '\n'
    return { text, eol, bom }
  } catch { return binary }
}

export function encode(content: Content): string {
  if ('binary' in content) return content.binary
  const prefix = content.bom ? '\uFEFF' : ''
  return toBase64(new TextEncoder().encode(prefix + content.text))
}

export function changes(draft: Draft) {
  const writes: {path: string; base64: string}[] = []
  const deletes: string[] = []
  for (const [path, content] of draft) {
    if (content === null) deletes.push(path)
    else writes.push({ path, base64: encode(content) })
  }
  return { writes, deletes }
}
