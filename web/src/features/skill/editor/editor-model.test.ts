import { describe, expect, it } from 'vitest'
import { changes, decode, encode, nextVersion, toBase64, validPath, validVersion, type Draft } from './editor-model'
import { readEvaluation } from '../evaluation'

describe('skill editor', () => {
  it('retains arbitrary binary files, text BOMs, line endings and multibyte characters', () => {
    for (const bytes of [new Uint8Array([0, 128, 255]), new TextEncoder().encode('\uFEFF示例\r\n✨\n'), new Uint8Array()]) {
      expect(encode(decode(toBase64(bytes)))).toBe(toBase64(bytes))
    }
  })
  it('sends only explicit edits and distinguishes a deletion from an empty file', () => {
    const draft: Draft = new Map()
    draft.set('new.txt', decode(''))
    draft.set('old.txt', null)
    expect(changes(draft)).toEqual({ writes: [{ path: 'new.txt', base64: '' }], deletes: ['old.txt'] })
    expect(validPath('sub/new.txt')).toBe(true)
    for (const path of ['../x', 'x/../y', '', '/x', 'a\\b', '.']) expect(validPath(path)).toBe(false)
  })
  it('requires an explicit increase for numeric versions and permits legacy registry labels', () => {
    expect(nextVersion('1.0.9')).toBe('1.0.10')
    expect(validVersion('1.0.9', '1.0.10')).toBe(true)
    expect(validVersion('4.x', '4.1.0')).toBe(true)
    for (const value of ['', '1.0', '1.0.0', 'V1.0', '../x', '0.1']) expect(validVersion('1.0', value)).toBe(false)
  })
  it('only displays an explicit attestation on the associated non-ready version', () => {
    const time = '2026-12-29T07:00:00Z'
    const metadata = { skillCard: { dependency: { is_ootb: 'no', configuredAt: time } } }
    expect(readEvaluation(JSON.stringify(metadata))?.configuredAt).toBe('')
    expect(readEvaluation(JSON.stringify({ ...metadata, configuredAt: time }))?.configuredAt).toBe(time)
    metadata.skillCard.dependency.is_ootb = 'yes'
    expect(readEvaluation(JSON.stringify({ ...metadata, configuredAt: time }))?.configuredAt).toBe('')
  })
})
