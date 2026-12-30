import { lazy, Suspense, useEffect, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { ArrowUpRight, BookOpen, Check, ChevronRight, Copy, Download, Focus, ListOrdered, Workflow } from 'lucide-react'
import { Button, buttonVariants } from '@/shared/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogTitle, DialogTrigger } from '@/shared/ui/dialog'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import { withBasePath } from '@/shared/lib/base-path'
import { useCopyToClipboard } from '@/shared/lib/clipboard'
import { APP_FRAME_CLASS_NAME } from '@/shared/lib/layout-frame'
import { cn } from '@/shared/lib/utils'
import { chapters, exampleFor, guide, modes, type ExampleMode } from './discovery-guide'

const Markdown = lazy(() => import('@/features/skill/markdown-renderer').then(m => ({ default: m.MarkdownRenderer })))
const modeIcons = { direct: Focus, auto: Workflow, manual: ListOrdered }

function CopyAction({ text, label, compact = false }: { text: string; label: string; compact?: boolean }) {
  const { t } = useTranslation()
  const [copied, copy] = useCopyToClipboard()
  const [failed, setFailed] = useState(false)
  const handleCopy = async () => {
    setFailed(false)
    try {
      await copy(text)
    } catch {
      setFailed(true)
    }
  }
  return <>
    <Button type="button" size={compact ? 'sm' : 'default'} variant={compact ? 'ghost' : 'outline'}
      className={cn(compact && 'text-slate-200 hover:bg-white/10 hover:text-white focus-visible:outline-sky-300')}
      onClick={handleCopy} data-analytics-id="guide.api.copy">
      {copied ? <Check className="size-4" aria-hidden /> : <Copy className="size-4" aria-hidden />}
      <span aria-live="polite">{copied ? t('apiGuide.copied') : label}</span>
    </Button>
    {failed && <span role="alert" className={cn('text-xs', compact ? 'text-amber-200' : 'text-destructive')}>{t('apiGuide.failed')}</span>}
  </>
}

function GuideActions() {
  const { t } = useTranslation()
  return <>
    <CopyAction text={guide} label={t('apiGuide.copyDoc')} />
    <a href={withBasePath('/task-discovery-api.md')} download="task-discovery-api.md"
      data-analytics-id="guide.api.download" className={buttonVariants({ variant: 'outline' })}>
      <Download className="size-4" aria-hidden />{t('apiGuide.download')}
    </a>
  </>
}

function Reader() {
  const { t } = useTranslation()
  const [index, setIndex] = useState(0)
  return <Dialog onOpenChange={open => { if (open) setIndex(0) }}>
    <DialogTrigger asChild>
      <Button type="button" data-analytics-id="guide.api.read"><BookOpen className="size-4" aria-hidden />{t('apiGuide.read')}</Button>
    </DialogTrigger>
    <DialogContent className="grid h-[min(90dvh,54rem)] w-[min(calc(100vw-1rem),72rem)] grid-cols-[minmax(0,1fr)] grid-rows-[auto_minmax(0,1fr)] gap-0 overflow-hidden p-0">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-4 py-4 pr-12 sm:pl-6 sm:pr-16">
        <div>
          <DialogTitle>{t('apiGuide.dialog')}</DialogTitle>
          <DialogDescription className="mt-1 text-xs">{t('apiGuide.hint')}</DialogDescription>
        </div>
        <div className="flex flex-wrap items-center gap-2"><GuideActions /></div>
      </div>
      <div className="grid min-h-0 grid-cols-[minmax(0,1fr)] grid-rows-[auto_minmax(0,1fr)] md:grid-cols-[16rem_minmax(0,1fr)] md:grid-rows-1">
        <nav className="min-w-0 border-b border-border bg-secondary/40 p-3 md:overflow-y-auto md:border-b-0 md:border-r" aria-label={t('apiGuide.toc')}>
          <select className="w-full rounded-md border border-border bg-card p-2 text-sm md:hidden" value={index}
            onChange={event => setIndex(Number(event.target.value))} aria-label={t('apiGuide.toc')}>
            {chapters.map(c => <option key={c.number} value={c.number}>{c.title}</option>)}
          </select>
          <div className="hidden space-y-1 md:block">
            {chapters.map(c => <button type="button" key={c.number} aria-current={index === c.number ? 'page' : undefined}
              className="block w-full rounded-lg px-3 py-2.5 text-left text-sm text-muted-foreground hover:bg-accent hover:text-foreground focus-visible:outline focus-visible:outline-2 focus-visible:outline-ring aria-[current=page]:bg-card aria-[current=page]:font-medium aria-[current=page]:text-foreground aria-[current=page]:shadow-sm"
              onClick={() => setIndex(c.number)}>{c.title}</button>)}
          </div>
        </nav>
        <article key={index} tabIndex={0} aria-label={chapters[index].title}
          className="min-w-0 overflow-y-auto overscroll-contain px-4 py-5 [overflow-wrap:anywhere] focus-visible:outline focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring sm:p-7 [&_td_code]:whitespace-normal [&_th]:normal-case [&_th]:tracking-normal max-sm:[&_td]:px-2 max-sm:[&_th]:px-2 max-sm:[&_td]:text-xs">
          <h3 className="text-xl font-semibold tracking-tight">{chapters[index].title}</h3>
          <Suspense fallback={<p role="status">{t('common.loading')}</p>}><Markdown content={chapters[index].body} /></Suspense>
          {index + 1 < chapters.length && <button type="button" className="mt-6 flex w-full items-center justify-end gap-2 border-t border-border py-4 text-right text-sm font-medium hover:underline"
            onClick={() => setIndex(index + 1)}>{chapters[index + 1].title}<ChevronRight className="size-4 shrink-0" aria-hidden /></button>}
        </article>
      </div>
    </DialogContent>
  </Dialog>
}

// A small, fixed set of tokens for the static samples. Render strings as text only.
function Highlight({ code }: { code: string }) {
  const tokens = code.split(/("(?:\\.|[^"\\])*"|\b(?:import|from|False|True|false|true|null|\d+)\b)/g)
  return <code>{tokens.map((part, i) => {
    if (i % 2 === 0) return part
    const color = part.startsWith('"')
      ? tokens[i + 1]?.startsWith(':') ? 'text-sky-300' : 'text-emerald-200'
      : /^\d/.test(part) ? 'text-amber-200' : 'text-violet-300'
    return <span className={color} key={i}>{part}</span>
  })}</code>
}

function Example({ mode }: { mode: ExampleMode }) {
  const { t } = useTranslation()
  const [view, setView] = useState('python')
  const sample = exampleFor(mode)
  return <Tabs value={view} onValueChange={setView} className="min-w-0 overflow-hidden rounded-2xl border border-slate-700 bg-[#141b25] text-slate-100 shadow-[var(--shadow-card)]">
    <div className="flex flex-wrap items-center justify-between gap-x-2 border-b border-white/10 bg-white/[.03] px-3 sm:px-5">
      <TabsList className="gap-4 border-none" aria-label={t('apiGuide.codeView')}>
        {(['python', 'response'] as const).map(id =>
          <TabsTrigger key={id} value={id} className="mb-0 data-[state=active]:border-emerald-300 text-sm text-slate-400 hover:text-white focus-visible:outline-sky-300 data-[state=active]:text-white">
            {t('apiGuide.' + id)}
          </TabsTrigger>)}
      </TabsList>
      <div className="flex flex-wrap items-center gap-2 py-1.5">
        <CopyAction key={mode + view} text={view === 'python' ? sample.python : sample.json}
          label={t(view === 'python' ? 'apiGuide.copyCode' : 'apiGuide.copyJson')} compact />
      </div>
    </div>
    {(['python', 'response'] as const).map(id => <TabsContent key={mode + id} value={id}
      className="h-[22rem] overflow-auto overscroll-contain p-4 focus-visible:ring-inset focus-visible:ring-sky-300 sm:h-[30rem] sm:p-5">
      <pre className="whitespace-pre-wrap font-mono text-[13px] leading-[19px] [overflow-wrap:anywhere]"><Highlight code={id === 'python' ? sample.python : sample.json} /></pre>
    </TabsContent>)}
    <div className="flex items-center gap-3 border-t border-white/10 px-4 py-3 text-xs leading-5 text-slate-300 sm:px-5">
      <span className="font-mono text-emerald-300">{view === 'python' ? 'Python 3' : '200 OK'}</span>
      <span className="min-w-0 flex-1 break-words">{t(view === 'python' ? 'apiGuide.env' : 'apiGuide.note')}</span>
    </div>
  </Tabs>
}

export function LandingApiGuide() {
  const { t } = useTranslation()
  const [mode, setMode] = useState<ExampleMode>('direct')
  // The landing route can mount after the browser has tried to follow the fragment.
  useEffect(() => {
    if (window.location.hash !== '#task-api') return
    const frame = requestAnimationFrame(() => document.getElementById('task-api')?.scrollIntoView())
    return () => cancelAnimationFrame(frame)
  }, [])

  return <section id="task-api" aria-labelledby="task-api-heading" className="scroll-mt-14 border-y border-border/70 bg-secondary/40 py-12 md:py-16">
    <div className={APP_FRAME_CLASS_NAME}>
      <div className="mb-7 flex flex-wrap items-end justify-between gap-5 sm:mb-9">
        <div className="max-w-2xl">
          <div className="mb-3 flex items-center gap-2.5 font-mono text-xs text-muted-foreground">
            <span className="rounded-md bg-emerald-100 px-2 py-1 font-semibold text-emerald-900 dark:bg-emerald-900/60 dark:text-emerald-200">POST</span>
            /api/v1/skills/discover
          </div>
          <h2 id="task-api-heading" className="text-3xl font-medium tracking-tight md:text-4xl">{t('apiGuide.title')}</h2>
          <p className="mt-3 text-base leading-relaxed text-muted-foreground">{t('apiGuide.subtitle')}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2"><Reader /><GuideActions /></div>
      </div>
      <div className="grid min-w-0 grid-cols-[minmax(0,1fr)] gap-5 lg:grid-cols-[minmax(18rem,0.85fr)_minmax(0,1.65fr)] lg:gap-12">
        <div className="min-w-0">
          <div className="grid grid-cols-3 gap-1.5 lg:grid-cols-1 lg:gap-2" role="group" aria-label={t('apiGuide.modes')}>
            {modes.map(id => {
              const Icon = modeIcons[id]
              return <button key={id} type="button" aria-pressed={id === mode} data-analytics-id="guide.api.mode" onClick={() => setMode(id)}
                className={cn('group flex min-w-0 items-center justify-center gap-3 rounded-xl border border-transparent px-1 py-3 text-center text-sm text-muted-foreground transition-colors hover:bg-card/70 focus-visible:outline focus-visible:outline-2 focus-visible:outline-ring lg:justify-start lg:p-5 lg:text-left',
                  mode === id && 'border-border bg-card text-foreground shadow-sm')}>
                <Icon className="hidden size-5 shrink-0 lg:block" aria-hidden />
                <span className="min-w-0 grow [overflow-wrap:anywhere]">
                  <span className="flex flex-col items-center gap-0.5 font-semibold lg:flex-row lg:gap-3 lg:text-base">
                    {t('apiGuide.' + id)}
                    <span className="font-mono text-xs font-normal text-muted-foreground">{id}</span>
                  </span>
                  <span className="mt-1 hidden text-sm leading-6 text-muted-foreground lg:block">{t('apiGuide.' + id + 'Help')}</span>
                </span>
                <ChevronRight className={cn('hidden size-4 shrink-0 lg:block', mode !== id && 'invisible')} aria-hidden />
              </button>
            })}
          </div>
          <p className="mt-3 text-sm text-muted-foreground lg:hidden">{t('apiGuide.' + mode + 'Help')}</p>
          <div className="mt-4 flex flex-wrap items-center gap-x-3 gap-y-1 text-sm lg:mt-6 lg:border-t lg:border-border lg:pt-5">
            <span className="text-muted-foreground">{t('apiGuide.auth')}</span>
            <Link to="/dashboard/tokens" className="inline-flex items-center gap-1 font-medium text-primary underline-offset-4 hover:underline">
              {t('apiGuide.tokenAction')}<ArrowUpRight className="size-4" aria-hidden />
            </Link>
          </div>
        </div>
        <Example mode={mode} />
      </div>
    </div>
  </section>
}
