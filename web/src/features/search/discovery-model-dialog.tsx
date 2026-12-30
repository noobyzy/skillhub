import { useId, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { CheckCircle2, Cpu, Database, Loader2, Settings2 } from 'lucide-react'
import { discoveryModels, type DiscoveryModelView, type DiscoveryProvider } from '@/api/client'
import { useAuth } from '@/features/auth/use-auth'
import { Button } from '@/shared/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from '@/shared/ui/dialog'
import { Input } from '@/shared/ui/input'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/shared/ui/tabs'

export function DiscoveryModelDialog() {
  if (import.meta.env.VITE_SKILLHUB_DISCOVERY_ENABLED !== 'true') return null
  return <AdminSettings />
}

function AdminSettings() {
  const { hasRole, user } = useAuth()
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  if (!user || !hasRole('SUPER_ADMIN')) return null
  return <Dialog open={open} onOpenChange={setOpen}>
    <DialogTrigger asChild>
      <Button type="button" variant="outline" className="gap-2 rounded-full">
        <Settings2 aria-hidden="true" className="size-4" />{t('models.title')}
      </Button>
    </DialogTrigger>
    <DialogContent className="max-h-[90dvh] w-[min(calc(100vw-2rem),34rem)] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>{t('models.title')}</DialogTitle>
        <DialogDescription>{t('models.description')}</DialogDescription>
      </DialogHeader>
      {open && <ModelTabs key={user.userId} viewer={user.userId} />}
    </DialogContent>
  </Dialog>
}

function ModelTabs({ viewer }: { viewer: string }) {
  const { t } = useTranslation()
  const queryKey = ['discovery-models', viewer]
  const query = useQuery({
    queryKey, queryFn: ({ signal }) => discoveryModels.read(signal), retry: false, gcTime: 0,
    refetchOnWindowFocus: false, refetchInterval: state => state.state.data?.indexReady === false ? 10000 : false,
    meta: { skipGlobalErrorHandler: true },
  })
  const data = query.data
  if (query.isError) return <p role="alert">{t('models.loadError')}</p>
  if (!data) return <p role="status">{t('common.loading')}</p>
  return <Tabs defaultValue="embedding">
    <TabsList className="grid w-full grid-cols-2">
      <TabsTrigger value="embedding"><Database className="mr-2 size-4" aria-hidden="true" />Embedding</TabsTrigger>
      <TabsTrigger value="llm"><Cpu className="mr-2 size-4" aria-hidden="true" />LLM</TabsTrigger>
    </TabsList>
    {(['embedding', 'llm'] as const).map(kind => <TabsContent key={kind} value={kind}>
      <div className="mb-4 mt-3 space-y-1 text-sm text-muted-foreground">
        <p>{t(kind === 'embedding' ? 'models.embeddingInfo' : 'models.llmInfo')}</p>
        {kind === 'embedding' && <p role="status" className="flex items-center gap-1.5 font-medium text-foreground">
          {data.indexReady ? <CheckCircle2 className="size-4" /> : <Loader2 className="size-4 animate-spin" />}
          {t(data.indexReady ? 'models.ready' : 'models.indexing')}
        </p>}
      </div>
      <ProviderForm kind={kind} value={data[kind]} queryKey={queryKey} />
    </TabsContent>)}
  </Tabs>
}

function ProviderForm({ kind, value, queryKey }: { kind: DiscoveryProvider; value: DiscoveryModelView; queryKey: string[] }) {
  const { t } = useTranslation()
  const cache = useQueryClient()
  const form = useRef<HTMLFormElement>(null)
  const keyHint = useId()
  const [changedUrl, setChangedUrl] = useState(false)
  const [confirmReset, setConfirmReset] = useState(false)
  const save = useMutation({
    // Only the reset flag enters the mutation cache. The write-only credential stays in the password field.
    mutationFn: (reset: boolean) => {
      if (reset) return discoveryModels.update(kind, { revision: value.revision, reset: true })
      const fields = new FormData(form.current!)
      return discoveryModels.update(kind, {
        revision: value.revision, url: String(fields.get('url')).trim(), model: String(fields.get('model')).trim(),
        key: String(fields.get('credential') || '') || undefined,
        maxConcurrency: Number(fields.get('maxConcurrency')), timeoutSeconds: Number(fields.get('timeoutSeconds')),
      })
    },
    retry: false,
    gcTime: 0,
    onSuccess: async data => {
      setChangedUrl(false)
      setConfirmReset(false)
      await cache.cancelQueries({ queryKey })
      cache.setQueryData(queryKey, data)
    },
    meta: { skipGlobalErrorHandler: true },
  })
  const dirty = () => {
    if (!save.isPending) save.reset()
    setConfirmReset(false)
  }
  return <form key={value.revision} ref={form} autoComplete="off" onChange={dirty}
    onSubmit={event => { event.preventDefault(); if (!save.isPending) save.mutate(false) }}>
    <fieldset className="min-w-0 space-y-3" inert={save.isPending} aria-busy={save.isPending}>
      <label className="block space-y-1 text-sm font-medium">
        <span>{t('models.url')}</span>
        <Input name="url" required type="url" maxLength={512} defaultValue={value.url} placeholder="https://api.example.com/v1"
          onChange={e => setChangedUrl(e.currentTarget.value.trim() !== value.url)} />
      </label>
      <label className="block space-y-1 text-sm font-medium">
        <span>{t('models.model')}</span>
        <Input name="model" required maxLength={160} defaultValue={value.model} />
      </label>
      <div>
        <label className="block space-y-1 text-sm font-medium">
          <span>{t('models.key')}</span>
          <Input name="credential" type="password" autoComplete="new-password" maxLength={4096} required={changedUrl}
            aria-describedby={keyHint} placeholder={t(value.keyConfigured ? 'models.configured' : 'models.newKey')} />
        </label>
        <p id={keyHint} className="mt-1 text-xs text-muted-foreground">{t(changedUrl ? 'models.requireKey' : 'models.keepKey')}</p>
      </div>
      <div className="grid grid-cols-2 gap-3">
        <label className="min-w-0 space-y-1 text-sm font-medium">
          <span>{t('models.concurrency')}</span>
          <Input name="maxConcurrency" required type="number" min={1} max={64} defaultValue={value.maxConcurrency} />
        </label>
        <label className="min-w-0 space-y-1 text-sm font-medium">
          <span>{t('models.timeout')}</span>
          <Input name="timeoutSeconds" required type="number" min={1} max={120} defaultValue={value.timeoutSeconds} />
        </label>
      </div>
      {save.isError && <p role="alert" className="text-sm text-destructive">{t('models.saveError')}</p>}
      {save.isSuccess && <p role="status" className="text-sm text-foreground">{t('models.saved')}</p>}
      <div className="flex flex-wrap items-center justify-end gap-2 border-t pt-4">
        {value.overridden && <Button type="button" variant="ghost" className="mr-auto" onClick={() => {
          if (confirmReset) save.mutate(true)
          else setConfirmReset(true)
        }}>{t(confirmReset ? 'models.confirm' : 'models.reset')}</Button>}
        <Button type="submit">{save.isPending ? t('models.saving') : t('models.save')}</Button>
      </div>
    </fieldset>
  </form>
}
