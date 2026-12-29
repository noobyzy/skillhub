import { describe, it, expect } from 'vitest'
import { downloadLine } from './command-download'

const target = {namespace:'example',slug:'demo',version:'1.2',skillId:42,restricted:true}
const info = {sha256:'a'.repeat(64),ticket:'z'.repeat(43)}
describe('download command', () => {
  it('requires a secure origin and never puts a credential in the URL', () => {
    expect(downloadLine('http://server',target,info)).toBe('')
    const line = downloadLine('https://server:82',target,info)
    expect(line).toContain("https://server:82/api/web/command-download'")
    expect(line).toContain('X-SkillHub-Ticket: ')
    expect(line).toContain('sha256sum -c')
    expect(line).toContain('mv -Tn')
  })
  it('does not interpolate shell metacharacters or invalid pins', () => {
    expect(downloadLine('https://server',{...target,slug:"a'b"},info)).toBe('')
    expect(downloadLine('https://server',target,{...info,pinnedPublicKey:'bad'})).toBe('')
    expect(downloadLine('https://server',target,{...info,sha256:'bad'})).toBe('')
  })
  it('respects subpaths and bypasses proxies only for a pinned registry host', () => {
    const line = downloadLine('https://registry:82/skills',target,{...info,pinnedPublicKey:'sha256//'+'A'.repeat(43)+'='})
    expect(line).toContain("--noproxy 'registry'")
    expect(line).toContain('https://registry:82/skills/api/web/command-download')
    expect(downloadLine('https://server/../site',target,info)).toBe('')
    expect(downloadLine('https://server/prefix;exit',target,info)).toBe('')
    expect(downloadLine('https://registry',target,info)).not.toContain('--insecure')
  })
  it('uses an exact, credential-free path for public versions', () => {
    const line = downloadLine('https://server',{...target,restricted:false},info)
    expect(line).toContain('/skills/example/demo/versions/1.2/download?skillId=42')
    expect(line).not.toContain(info.ticket)
  })
})
