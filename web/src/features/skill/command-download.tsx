import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { fetchJson } from '@/api/client'
import type { components } from '@/api/generated/schema'
import { resolvePublicRegistryUrl } from '@/shared/lib/registry-url'
import { Button } from '@/shared/ui/button'
import { useAuth } from '@/features/auth/use-auth'
import { useCopyToClipboard } from '@/shared/lib/clipboard'
import { Check, Copy, RefreshCw } from 'lucide-react'

type Download = components['schemas']['CommandDownloadResponse']
interface Target { namespace: string; slug: string; version: string; skillId: number; restricted: boolean }

function route(target: Target) {
  return `/api/web/skills/${encodeURIComponent(target.namespace.replace(/^@/, ''))}/${encodeURIComponent(target.slug)}/versions/${encodeURIComponent(target.version)}`
}

export function downloadLine(origin: string, target: Target, data: Download) {
  if (!/^[\p{L}\p{N}\p{So}-]+$/u.test(target.slug) || !/^[a-f0-9]{64}$/.test(data.sha256 ?? '')
      || !Number.isSafeInteger(target.skillId) || !/^https?:\/\/[\w.:[\]-]+(?:\/[\w.-]+)*$/.test(origin)) return ''
  let hostname
  try {
    const url = new URL(origin)
    if (origin.split('/').some(part => part === '..' || part === '.')) return ''
    hostname = url.hostname.replace(/^\[|\]$/g, '')
  } catch { return '' }
  if (target.restricted && (!origin.startsWith('https://') || !/^[\w-]{43}$/.test(data.ticket ?? ''))) return ''
  const path = target.restricted ? '/api/web/command-download' : `${route(target)}/download?skillId=${target.skillId}`
  if (path.includes("'")) return ''
  const header = target.restricted ? ` -H 'X-SkillHub-Ticket: ${data.ticket}'` : ''
  // A self-hosted registry may pin the actual TLS key instead of relying on a public CA.
  const pin = data.pinnedPublicKey
  if (pin && !/^sha256\/\/[A-Za-z0-9+/]{43}=$/.test(pin)) return ''
  const tls = pin && origin.startsWith('https://') ? ` --noproxy '${hostname}' --insecure --pinnedpubkey '${pin}'` : ''
  return `(set -eu; d='./${target.slug}'; test ! -e "$d" && test ! -L "$d" || exit 1; w=$(mktemp -d ./.skillhub.XXXXXXXX); trap 'rm -rf -- "$w"' EXIT; curl -q -fsS${tls}${header} '${origin}${path}' -o "$w/skill.zip"; printf '%s  %s\\n' '${data.sha256}' "$w/skill.zip" | sha256sum -c -; unzip -q "$w/skill.zip" -d "$w/content"; mv -Tn -- "$w/content" "$d"; test ! -e "$w/content")`
}

export function CommandDownload(target: Target) {
  const { t } = useTranslation()
  const { user } = useAuth()
  const [copied,copy] = useCopyToClipboard()
  const request = useQuery({
    queryKey: ['command-download',target,user?.userId],
    queryFn: ({ signal }) => fetchJson<Download>(`${route(target)}/command?skillId=${target.skillId}`, {
      signal, headers: { 'X-SkillHub-Command': '1' }, cache: 'no-store',
    }),
    refetchOnWindowFocus: false, refetchOnReconnect: false, gcTime: 0, retry: false,
  })
  const origin = resolvePublicRegistryUrl(window.__SKILLHUB_RUNTIME_CONFIG__?.appBaseUrl, window.location.origin)
  const line = request.data && !request.isFetching ? downloadLine(origin,target,request.data) : ''
  return <div className="min-w-0 space-y-3 text-sm">
    {request.isFetching ? <p role="status">{t('common.loading')}</p> : line ? <>
      <div className="flex min-w-0 items-center gap-2 rounded-md border bg-muted/50 p-2">
        <code className="min-w-0 flex-1 overflow-x-auto whitespace-nowrap py-2 text-xs" tabIndex={0}>{line}</code>
        <Button type="button" size="icon" variant="ghost" aria-label={t(copied ? 'copyButton.copied' : 'copyButton.copy')} onClick={() => void copy(line)}>
          {copied ? <Check size={16}/> : <Copy size={16}/>}
        </Button>
      </div>
      <p>{t('evaluation.save', { slug:target.slug })}</p>
      <p className="text-xs leading-5 text-muted-foreground">{t(target.restricted ? 'evaluation.private' : 'evaluation.public')}</p>
    </> : <p role="alert">{t('evaluation.commandError')}</p>}
    {(target.restricted || !line) && <Button type="button" size="sm" variant="outline" disabled={request.isFetching} onClick={() => void request.refetch()}>
      <RefreshCw size={14} className="mr-2" />{t('evaluation.renew')}
    </Button>}
  </div>
}
