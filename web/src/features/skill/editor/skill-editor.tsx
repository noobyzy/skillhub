import { lazy, Suspense, useEffect, useMemo, useRef, useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { ArrowRight, CheckCircle, FileCode2, FilePlus2, FolderOpen, RotateCcw, Search, Trash2, Upload, X } from 'lucide-react'
import { ensureCsrfHeaders, fetchJson, ApiError } from '@/api/client'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '@/shared/ui/dialog'
import { cn } from '@/shared/lib/utils'
import { isPrecheckConfirmationMessage } from '@/features/publish/publish-error-utils'
import { changes, decode, nextVersion, rootDocument, toBase64, validPath, validVersion } from './editor-model'
import type { Content, Draft, EditRequest, EditResult, Manifest } from './editor-model'

const CodePane = lazy(() => import('./code-pane'))
const FileDiff = lazy(() => import('@/features/review/review-file-diff'))
const Markdown = lazy(() => import('react-markdown'))

interface Props {
  skillId: number
  baseId: number
  coordinate: string
  userId: string
  onClose: () => void
  onSubmitted: (result: EditResult) => void
}

function BinaryView({ path, data }: { path: string; data: string }) {
  const { t } = useTranslation()
  const extension = path.split('.').pop()?.toLowerCase()
  const type = extension === 'jpg' ? 'jpeg' : extension
  const image = type && ['png', 'jpeg', 'gif', 'webp'].includes(type)
  return <div className="flex h-full flex-col items-center justify-center gap-4 overflow-auto p-5 text-center">
    {image && <img src={`data:image/${type};base64,${data}`} className="max-h-[65%] max-w-full object-contain" alt={path} />}
    <p className="text-sm text-muted-foreground">{t('editor.binary')}</p>
    <a className="text-sm text-primary underline" href={`data:application/octet-stream;base64,${data}`} download={path.split('/').pop()}>{t('editor.download')}</a>
  </div>
}

export default function SkillEditor({ skillId, baseId, coordinate, userId, onClose, onSubmitted }: Props) {
  const { t } = useTranslation()
  const endpoint = `/api/web/skill-editor/${skillId}/${baseId}`
  const [draft, setDraft] = useState<Draft>(() => new Map())
  const [path, setPath] = useState(rootDocument)
  const [filter, setFilter] = useState('')
  const [creating, setCreating] = useState(false)
  const [newPath, setNewPath] = useState('')
  const [version, setVersion] = useState('')
  const [configured, setConfigured] = useState(false)
  const [distribution, setDistribution] = useState(false)
  const [review, setReview] = useState(false)
  const [mode, setMode] = useState<'edit' | 'diff' | 'preview'>('edit')
  const [revision, setRevision] = useState(0)
  const [error, setError] = useState('')
  const [reading, setReading] = useState(false)
  const upload = useRef<HTMLInputElement>(null)
  const queryKey = ['skill-editor', userId, skillId, baseId]
  const manifest = useQuery({
    queryKey, queryFn: () => fetchJson<Manifest>(endpoint, { cache: 'no-store' }),
    retry: false, gcTime: 0, staleTime: Infinity,
  })
  const originals = useMemo(() => new Set(manifest.data?.files?.flatMap(item => item.path ? [item.path] : [])), [manifest.data])
  const paths = useMemo(() => [...new Set([...originals, ...draft.keys()])].sort((a, b) =>
    a === rootDocument ? -1 : b === rootDocument ? 1 : a.localeCompare(b)), [draft, originals])
  const file = useQuery({
    queryKey: [...queryKey, path],
    queryFn: async () => decode(await fetchJson<string>(`${endpoint}/file?path=${encodeURIComponent(path)}`, { cache: 'no-store' })),
    enabled: originals.has(path), retry: false, gcTime: 0, staleTime: Infinity,
  })
  const commit = useMutation({
    mutationFn: async (payload: EditRequest) => fetchJson<EditResult>(endpoint, {
      method: 'POST', headers: await ensureCsrfHeaders({ 'Content-Type': 'application/json' }), body: JSON.stringify(payload), timeoutMs: 900000,
    }),
    gcTime: 0, retry: false, onSuccess: onSubmitted,
  })
  const warning = commit.error instanceof ApiError && (commit.error.errorCode === 'error.skill.publish.precheck.confirmRequired'
    || isPrecheckConfirmationMessage(commit.error.message))
  const current = manifest.data?.version ?? ''
  const active = draft.has(path) ? draft.get(path) : file.data
  const oldText = file.data && 'text' in file.data ? file.data.text : ''
  const isChanged = draft.has(path)
  const canDiff = isChanged && active && 'text' in active && (!originals.has(path) || (file.data && 'text' in file.data))
    && active.text.length + oldText.length < 300000
  const canPreview = active && 'text' in active && /\.md$/i.test(path)
  const statusChanged = manifest.data?.requiresSetup && configured !== Boolean(manifest.data.configured)
  const canSubmit = (draft.size > 0 || statusChanged) && validVersion(current, version) && distribution && !commit.isPending
  const busy = reading || commit.isPending
  const dirty = draft.size > 0 || (review && Boolean(statusChanged))
  const loading = <p role="status" className="p-5 text-sm text-muted-foreground">{t('common.loading')}</p>

  useEffect(() => {
    if (!dirty) return
    const guard = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = '' }
    window.addEventListener('beforeunload', guard)
    return () => window.removeEventListener('beforeunload', guard)
  }, [dirty])

  function close() {
    if (!busy && (!dirty || window.confirm(t('editor.discard')))) onClose()
  }
  function select(name: string) {
    setPath(name)
    setMode('edit')
    setError('')
  }
  function update(name: string, value: Content | null | undefined) {
    setDraft(prev => {
      const next = new Map(prev)
      if (value === undefined) next.delete(name)
      else next.set(name, value)
      return next
    })
  }
  function undo() {
    if (active && !window.confirm(t('editor.undoConfirm', { path }))) return
    update(path, undefined)
    setRevision(n => n + 1)
    select(originals.has(path) ? path : rootDocument)
  }
  function remove() {
    if (path === rootDocument || !window.confirm(t('editor.deleteConfirm', { path }))) return
    update(path, originals.has(path) ? null : undefined)
    select(originals.has(path) ? path : rootDocument)
  }
  function create() {
    if (!validPath(newPath) || paths.some(name => name.toLowerCase() === newPath.toLowerCase())) {
      setError(t('editor.invalidPath'))
      return
    }
    update(newPath, { text: '', eol: '\n', bom: false })
    select(newPath)
    setCreating(false)
    setNewPath('')
    setFilter('')
  }
  async function replace(input: File) {
    if (input.size > 10 * 1024 * 1024) return setError(t('editor.tooLarge'))
    setReading(true)
    try {
      const content = decode(toBase64(new Uint8Array(await input.arrayBuffer())))
      if (path === rootDocument && 'binary' in content) return setError(t('editor.invalidDocument'))
      update(path, content)
      setRevision(n => n + 1)
      select(path)
    } catch { setError(t('editor.readError')) }
    finally { setReading(false) }
  }
  function submit() {
    if (!canSubmit) return
    const delta = changes(draft)
    if (delta.writes.reduce((n, item) => n + Math.floor(item.base64.replace(/=+$/, '').length * 3 / 4), 0) > 32 * 1024 * 1024) {
      setError(t('editor.tooLarge'))
      return
    }
    commit.mutate({ ...delta, version, configured, confirmDistribution: distribution, confirmWarnings: warning })
  }
  function status(name: string) {
    if (!draft.has(name)) return ''
    return draft.get(name) === null ? t('editor.removed') : originals.has(name) ? t('editor.modified') : t('editor.added')
  }
  const shown = paths.filter(name => name.toLowerCase().includes(filter.toLowerCase()))

  return <Dialog open onOpenChange={open => { if (!open) close() }}>
    <DialogContent hideClose className="flex h-[94dvh] max-h-[94dvh] w-[96vw] max-w-[1440px] flex-col gap-0 overflow-hidden p-0">
      <header className="flex flex-wrap items-center justify-between gap-3 border-b px-4 py-3 sm:px-6">
        <div className="min-w-0 flex-1">
          <DialogTitle className="text-base">{t(review ? 'editor.review' : 'editor.title')}</DialogTitle>
          <DialogDescription className="truncate pt-1 font-mono text-xs">{coordinate} · {current}</DialogDescription>
        </div>
        <Button size="icon" variant="ghost" disabled={busy} onClick={close} aria-label={t('editor.close')}><X size={18} /></Button>
      </header>
      {manifest.isLoading ? loading : manifest.isError ? <div className="space-y-3 p-5">
        <p role="alert">{manifest.error.message}</p><Button onClick={() => void manifest.refetch()}>{t('evaluation.retry')}</Button>
      </div> : review ? (
        <div className="flex-1 overflow-y-auto bg-muted/20">
          <div className="mx-auto grid max-w-5xl gap-6 p-4 sm:p-8 md:grid-cols-[2fr_3fr]">
            <section className="min-w-0 space-y-3">
              <h3 className="text-sm font-semibold">{t('editor.count', { count: draft.size })}</h3>
              {!draft.size && <p className="text-sm">{t('editor.statusOnly')}</p>}
              <ul className="divide-y rounded-xl border bg-card text-sm empty:hidden">{[...draft.keys()].map(name =>
                <li key={name} className="flex items-center justify-between gap-3 p-3">
                  <span className="break-all font-mono text-xs">{name}</span>
                  <span className={cn('shrink-0 text-xs', draft.get(name) === null ? 'text-destructive' : 'text-primary')}>{status(name)}</span>
                </li>)}</ul>
              <p className="text-xs leading-5 text-muted-foreground">{t('editor.syncHint')}</p>
            </section>
            <section className="min-w-0 space-y-5 rounded-xl border bg-card p-4 sm:p-6">
              <div className="space-y-2">
                <label className="text-sm font-semibold" htmlFor="skill-edit-version">{t('editor.version')}</label>
                <div className="flex items-center gap-3">
                  <code className="max-w-[30%] truncate text-sm">{current}</code><ArrowRight size={16} className="shrink-0 text-muted-foreground" />
                  <Input id="skill-edit-version" aria-invalid={!!version && !validVersion(current, version)}
                    placeholder={nextVersion(current)} maxLength={64} disabled={commit.isPending} value={version}
                    onChange={event => { setVersion(event.target.value); commit.reset() }} />
                  <Button variant="outline" size="sm" disabled={commit.isPending} onClick={() => { setVersion(nextVersion(current)); commit.reset() }}>{t('editor.bump')}</Button>
                </div>
                <p className={cn('text-xs leading-5', version && !validVersion(current, version) ? 'text-destructive' : 'text-muted-foreground')}>{t('editor.versionHint')}</p>
              </div>
              {manifest.data?.requiresSetup && <label className="flex cursor-pointer items-start gap-3 rounded-lg border bg-muted/20 p-3">
                <input className="mt-1 size-4 shrink-0 accent-primary" type="checkbox" disabled={commit.isPending} checked={configured} onChange={event => setConfigured(event.target.checked)} />
                <span><span className="block text-sm font-medium">{t('editor.attest')}</span>
                  <span className="mt-1 block text-xs leading-5 text-muted-foreground">{t('editor.attestHint')}</span></span>
              </label>}
              <label className="flex cursor-pointer items-start gap-3 rounded-lg border border-amber-500/30 bg-amber-500/5 p-3 text-sm leading-6">
                <input className="mt-1 size-4 shrink-0 accent-primary" type="checkbox" disabled={commit.isPending} checked={distribution} onChange={event => setDistribution(event.target.checked)} />
                <span>{t('editor.distribution')}</span>
              </label>
              {commit.error && <p role="alert" className="whitespace-pre-line break-words text-sm text-destructive">{commit.error.message}</p>}
            </section>
          </div>
        </div>
      ) : (
        <div className="grid min-h-0 flex-1 grid-rows-[minmax(125px,28%)_1fr] md:grid-cols-[minmax(245px,24%)_1fr] md:grid-rows-1">
          <aside className="flex min-h-0 min-w-0 flex-col border-b bg-muted/25 md:border-b-0 md:border-r">
            <div className="flex items-center justify-between gap-2 px-3 pb-2 pt-3">
              <h3 className="flex items-center gap-2 text-sm font-semibold"><FolderOpen size={16} />{t('editor.files', { count: paths.length })}</h3>
              <Button variant="ghost" size="xs" disabled={reading} onClick={() => { setCreating(!creating); setError('') }}><FilePlus2 size={15} />{t('editor.new')}</Button>
            </div>
            <div className="px-3 pb-2">
              {creating ? <form className="flex gap-1" onSubmit={event => { event.preventDefault(); create() }}>
                <Input autoFocus className="min-w-0" aria-label={t('editor.path')} placeholder="config/settings.json" value={newPath} onChange={event => setNewPath(event.target.value)} />
                <Button type="submit" size="sm">{t('editor.create')}</Button>
              </form> : <div className="relative">
                <Search size={15} className="absolute left-3 top-1/2 -translate-y-1/2 text-muted-foreground" />
                <Input className="h-8 pl-9" placeholder={t('editor.search')} aria-label={t('editor.search')} value={filter} onChange={event => setFilter(event.target.value)} />
              </div>}
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-3">
              {!shown.length && <p className="p-2 text-sm text-muted-foreground">{t('editor.empty')}</p>}
              {shown.map(name => <button key={name} type="button" disabled={reading}
                aria-pressed={path === name} onClick={() => select(name)} title={name}
                className={cn('flex w-full items-center gap-2 rounded-md px-2 py-2 text-left text-xs hover:bg-accent',
                  path === name && 'bg-primary/10 text-primary', draft.get(name) === null && 'text-destructive')}>
                <FileCode2 className="shrink-0" size={15} />
                <span className={cn('min-w-0 flex-1 break-all font-mono leading-5', draft.get(name) === null && 'line-through')}>{name}</span>
                {draft.has(name) && <span className="shrink-0 text-[11px]">{status(name)}</span>}
              </button>)}
            </div>
          </aside>
          <section className="flex min-h-0 min-w-0 flex-col">
            <div className="flex flex-wrap items-center gap-1 border-b px-3 py-2">
              <span className="mr-auto min-w-24 flex-1 truncate font-mono text-xs" title={path}>{path}</span>
              {canPreview && <Button size="xs" variant={mode === 'preview' ? 'secondary' : 'ghost'} onClick={() => setMode(mode === 'preview' ? 'edit' : 'preview')}>{t(mode === 'preview' ? 'editor.edit' : 'editor.preview')}</Button>}
              {canDiff && <Button size="xs" variant={mode === 'diff' ? 'secondary' : 'ghost'} onClick={() => setMode(mode === 'diff' ? 'edit' : 'diff')}>{t(mode === 'diff' ? 'editor.edit' : 'editor.diff')}</Button>}
              {isChanged && <Button size="xs" variant="ghost" disabled={busy} onClick={undo}><RotateCcw size={14} />{t('editor.undo')}</Button>}
              <input type="file" className="hidden" ref={upload} aria-label={t('editor.replace')} onChange={event => {
                const file = event.target.files?.[0]
                event.target.value = ''
                if (file) void replace(file)
              }} />
              <Button size="xs" variant="ghost" disabled={busy} onClick={() => upload.current?.click()}><Upload size={14} />{t('editor.replace')}</Button>
              {path !== rootDocument && active !== null && <Button size="xs" variant="ghost" className="text-destructive" disabled={busy} onClick={remove}><Trash2 size={14} />{t('editor.delete')}</Button>}
            </div>
            <div className="min-h-0 flex-1 overflow-auto">
              <Suspense fallback={loading}>
                {active === null ? <p className="p-6 text-sm text-muted-foreground">{t('editor.deletedHint')}</p>
                  : active === undefined ? file.error ? <div role="alert" className="space-y-2 p-4">
                    <p>{file.error.message}</p><Button onClick={() => void file.refetch()}>{t('evaluation.retry')}</Button>
                  </div> : loading
                  : 'binary' in active ? <BinaryView path={path} data={active.binary} />
                  : mode === 'preview' && canPreview ? <div className="prose max-w-none break-words p-6 dark:prose-invert">
                    <Markdown skipHtml components={{ img: ({ alt }) => <span>{alt}</span>, a: ({ children }) => <span>{children}</span> }}>{active.text}</Markdown>
                  </div>
                  : mode === 'diff' && canDiff ? <FileDiff oldText={oldText} newText={active.text} />
                  : <CodePane key={`${path}:${revision}`} path={path} value={active.text} onChange={text => {
                    const value = text.replace(/\n/g, active.eol)
                    update(path, file.data && 'text' in file.data && file.data.text === value && file.data.bom === active.bom
                      ? undefined : { ...active, text: value })
                  }} />}
              </Suspense>
            </div>
          </section>
        </div>
      )}
      {error && <p role="alert" className="border-t px-4 py-2 text-sm text-destructive">{error}</p>}
      <footer className="flex flex-wrap items-center justify-end gap-2 border-t px-4 py-3 sm:px-6">
        <span className="mr-auto text-xs text-muted-foreground">{review ? t('editor.reviewHint') : t('editor.count', { count: draft.size })}</span>
        {!review && <span className="mr-2 hidden text-xs text-muted-foreground lg:inline">{t('editor.shortcuts')}</span>}
        {review ? <>
          <Button variant="outline" disabled={busy} onClick={() => { commit.reset(); setDistribution(false); setConfigured(false); setError(''); setReview(false) }}>{t('editor.back')}</Button>
          <Button data-analytics-id="skill.editor.submit" disabled={!canSubmit} onClick={submit}><CheckCircle size={16} />{t(commit.isPending ? 'editor.submitting' : warning ? 'editor.continue' : 'editor.submit')}</Button>
        </> : <Button disabled={(!draft.size && !manifest.data?.requiresSetup) || busy} onClick={() => { setReview(true); setError('') }}>{t(!draft.size && manifest.data?.requiresSetup ? 'editor.status' : 'editor.review')}<ArrowRight size={16} /></Button>}
      </footer>
    </DialogContent>
  </Dialog>
}
