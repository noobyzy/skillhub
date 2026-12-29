import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { FolderUp } from 'lucide-react'
import { ensureCsrfHeaders, fetchJson } from '@/api/client'
import type { components } from '@/api/generated/schema'
import { useAuth } from '@/features/auth/use-auth'
import { useMyNamespaces } from '@/shared/hooks/use-namespace-queries'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/shared/ui/select'

type Row = components['schemas']['CardImportRow']
const chunkSize = 4 * 1024 * 1024
const kinds = ['CREATE', 'UPDATE_CARD', 'SKIP', 'CONFLICT', 'INVALID']
const changes = (row: Row) => row.action === 'CREATE' || row.action === 'UPDATE_CARD'

async function sha256(bytes: ArrayBuffer) {
  const digest = await crypto.subtle.digest('SHA-256', bytes)
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2,'0')).join('')
}

// Hash the ordered chunks, not just names and sizes. Changing either file
// must never append bytes to a different, partially uploaded batch.
async function fingerprint(file: File) {
  const hashes: string[] = []
  for (let start = 0; start < file.size; start += chunkSize) {
    hashes.push(await sha256(await file.slice(start, start + chunkSize).arrayBuffer()))
  }
  return hashes
}

async function post<T>(path: string, body?: FormData) {
  return fetchJson<T>(path, { method:'POST', headers:await ensureCsrfHeaders(), body, timeoutMs:900000 })
}

export function CardImport() {
  const { user } = useAuth()
  if (!user?.platformRoles?.includes('SUPER_ADMIN')) return null
  return <ImportForm key={user.userId} />
}

function ImportForm() {
  const { t } = useTranslation()
  const { data: namespaces } = useMyNamespaces()
  const cache = useQueryClient()
  const [namespace,setNamespace] = useState('')
  const [archive,setArchive] = useState<File>()
  const [cards,setCards] = useState<File>()
  const [confirm,setConfirm] = useState(false)
  const [progress,setProgress] = useState('')
  const [visibility,setVisibility] = useState('NAMESPACE_ONLY')
  const preview = useMutation({
    mutationFn: async () => {
      if (!archive || !cards || !namespace) throw new Error('Missing inputs')
      setProgress(t('evaluation.checking'))
      const pairs = [
        { name:'archive', file:archive, hashes:await fingerprint(archive) },
        { name:'cards', file:cards, hashes:await fingerprint(cards) },
      ]
      const key = await sha256(new TextEncoder().encode(JSON.stringify(pairs.map(pair => pair.hashes))).buffer)
      const batch = [key.slice(0,8),key.slice(8,12),key.slice(12,16),key.slice(16,20),key.slice(20,32)].join('-')
      const path = `/api/web/card-imports/${batch}`
      let complete = 0
      for (const { name,file,hashes } of pairs) {
        const endpoint = `${path}/chunks/${name}`
        let offset = await fetchJson<number>(endpoint, { cache:'no-store' })
        if (offset > file.size || (offset < file.size && offset % chunkSize)) throw new Error('Unexpected offset')
        while (offset < file.size) {
          const body = new FormData()
          const chunk = file.slice(offset, offset + chunkSize)
          body.set('file',chunk,'part')
          const next = await post<number>(`${endpoint}?offset=${offset}&sha256=${hashes[offset/chunkSize]}`,body)
          if (next !== offset + chunk.size) throw new Error('Unexpected offset')
          offset = next
          setProgress(t('evaluation.uploading',{progress:Math.floor(100*(complete+offset)/(archive.size+cards.size))}))
        }
        complete += file.size
      }
      setProgress(t('evaluation.checking'))
      const rows = await post<Row[]>(`${path}/preview?namespace=${encodeURIComponent(namespace)}`)
      return { rows, path, namespace }
    },
  })
  const commit = useMutation({
    mutationFn: async () => {
      if (!preview.data) return 0
      const { rows,path,namespace:target } = preview.data
      const selected = rows.filter(changes)
      let done = 0
      for (const row of selected) {
        setProgress(t('evaluation.writing',{done,count:selected.length}))
        const params = new URLSearchParams({namespace:target,visibility,confirmWarnings:String(confirm)})
        await post<Row>(`${path}/items/${row.index}?${params}`)
        done++
      }
      return done
    },
    onSettled: () => void cache.invalidateQueries({queryKey:['skills']}),
  })
  const rows = preview.data?.rows ?? []
  const count = rows.filter(changes).length
  const warning = rows.some(row => changes(row) && (row.versionConflict || row.warnings?.length))
  const busy = preview.isPending || commit.isPending
  const reset = () => { preview.reset(); commit.reset(); setConfirm(false) }
  return <details className="rounded-xl border bg-card p-5">
    <summary className="cursor-pointer font-semibold"><FolderUp className="mx-2 inline-block" size={18} aria-hidden/>{t('evaluation.batch')}</summary>
    <fieldset disabled={busy} className="mt-4 min-w-0 space-y-4 text-sm">
      <p className="text-muted-foreground">{t('evaluation.intro')}</p>
      <div className="grid gap-4 sm:grid-cols-2">
        <label className="min-w-0 space-y-2"><span>{t('evaluation.archive')}</span>
          <Input type="file" accept=".gz,.tgz" onChange={e => { reset();setArchive(e.target.files?.[0]) }}/>
        </label>
        <label className="min-w-0 space-y-2"><span>{t('evaluation.cards')}</span>
          <Input type="file" accept=".json" onChange={e => { reset();setCards(e.target.files?.[0]) }}/>
        </label>
        <Select value={namespace} disabled={busy} onValueChange={value => { reset();setNamespace(value) }}>
          <SelectTrigger aria-label={t('evaluation.namespace')}><SelectValue placeholder={t('evaluation.choose')}/></SelectTrigger>
          <SelectContent>{namespaces?.filter(ns => ns.type === 'TEAM' && ns.status === 'ACTIVE').map(ns =>
            <SelectItem key={ns.slug} value={ns.slug}>@{ns.slug}</SelectItem>)}</SelectContent>
        </Select>
        <Select value={visibility} disabled={busy} onValueChange={setVisibility}>
          <SelectTrigger aria-label={t('publish.visibility')}><SelectValue/></SelectTrigger>
          <SelectContent>
            <SelectItem value="NAMESPACE_ONLY">{t('evaluation.members')}</SelectItem>
            <SelectItem value="PUBLIC">{t('evaluation.publish')}</SelectItem>
          </SelectContent>
        </Select>
      </div>
      <Button type="button" variant="outline" disabled={busy || !namespace || !archive?.size || !cards?.size} onClick={() => { reset();preview.mutate() }}>{t('evaluation.preview')}</Button>
      {rows.length > 0 && <>
        <div className="flex flex-wrap gap-4">{kinds.map(kind =>
          <span key={kind}>{t(`evaluation.${kind}`)} <b className="font-mono">{rows.filter(row => row.action === kind).length}</b></span>)}</div>
        <details open={warning || rows.some(row => row.action === 'INVALID' || row.action === 'CONFLICT')}>
          <summary className="cursor-pointer">{t('evaluation.details')}</summary>
          <ol className="mt-2 max-h-72 divide-y overflow-auto rounded-lg border px-3">
            {rows.map(row => <li key={row.index} className="space-y-1 py-2 [overflow-wrap:anywhere]">
              <div className="flex flex-wrap gap-2"><strong>{row.slug}</strong><span>{row.version} · {row.versionSource}</span>
                <span>{t('evaluation.files',{count:row.fileCount ?? 0})}</span>
                <span className="ml-auto">{t(`evaluation.${row.action}`)}</span></div>
              <p className="text-xs text-muted-foreground">{row.source}</p>
              {row.versionConflict && <strong>{t('evaluation.versionConflict')}</strong>}
              {row.warnings?.map((w,i) => <p key={i} className="text-xs text-amber-800 dark:text-amber-300">{w}</p>)}
            </li>)}
          </ol>
        </details>
        {warning && <label className="flex items-start gap-2"><input type="checkbox" checked={confirm} onChange={e => setConfirm(e.target.checked)}/>{t('evaluation.confirm')}</label>}
        {count > 0 && !commit.isSuccess && <Button type="button" disabled={busy || (warning && !confirm)} onClick={() => commit.mutate()}>{t('evaluation.commit',{count})}</Button>}
      </>}
      {busy && <p role="status">{progress}</p>}
      {commit.isSuccess && <p role="status">{t('evaluation.done',{count:commit.data})}</p>}
      {(preview.error || commit.error) && <p role="alert" className="text-destructive">{t('evaluation.error')} {(preview.error || commit.error)?.message}</p>}
    </fieldset>
  </details>
}
