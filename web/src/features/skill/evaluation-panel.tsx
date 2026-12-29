import { formatLocalDateTime } from '@/shared/lib/date-time'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useQuery } from '@tanstack/react-query'
import { Check, ChevronDown, CheckCircle, Minus, Settings2 } from 'lucide-react'
import { fetchJson } from '@/api/client'
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogTrigger } from '@/shared/ui/dialog'
import { Card } from '@/shared/ui/card'
import { cn } from '@/shared/lib/utils'
import { horizontal, systems, vertical, type Evaluation } from './evaluation'
import './evaluation.css'

const osNames = ['Linux', 'Windows', 'macOS', 'Android', 'iOS', 'HarmonyOS']
const positions = ['generalMethod', 'specificMethod', 'generalKnowledge', 'specificKnowledge']
const colors = ['text-muted-foreground', 'text-red-700 dark:text-red-300', 'text-amber-800 dark:text-amber-300', 'text-emerald-700 dark:text-emerald-300']

export function Readiness({ value, configuredAt }: { value?: string; configuredAt?: string }) {
  const { t, i18n } = useTranslation()
  if (value === 'no' && configuredAt && Number.isFinite(Date.parse(configuredAt))) {
    return <span className="inline-flex flex-wrap items-center gap-x-2 gap-y-1 text-xs">
      <s className="text-muted-foreground">{t('evaluation.no')}</s>
      <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/10 px-2 py-1 font-medium text-emerald-800 dark:text-emerald-300">
        <CheckCircle size={14} aria-hidden />{t('editor.configured')}
      </span>
      <time dateTime={configuredAt} className="text-muted-foreground">{t('editor.updated', {
        time: formatLocalDateTime(configuredAt, i18n.language, { dateStyle: 'short', timeStyle: 'short' }),
      })}</time>
    </span>
  }
  const ready = value === 'yes'
  const Icon = ready ? CheckCircle : Settings2
  if (!ready && value !== 'no') return null
  return <span className={cn('inline-flex items-center gap-1.5 rounded-full px-2 py-1 text-xs font-medium',
    ready ? 'bg-emerald-500/10 text-emerald-800 dark:text-emerald-300' : 'bg-amber-500/10 text-amber-900 dark:text-amber-300')}>
    <Icon size={14} aria-hidden />{t(ready ? 'evaluation.yes' : 'evaluation.no')}
  </span>
}

function Capabilities({ card }: { card: Evaluation }) {
  const { t } = useTranslation()
  const catalog = useQuery({
    queryKey: ['labels', 'capabilities'],
    queryFn: () => fetchJson<Record<string, string>>('/api/web/labels/capabilities'),
    staleTime: 3600000,
  })
  const categories = [...new Set(Object.values(catalog.data ?? {}))]
  return <section className="min-w-0">
    <div className="flex flex-wrap items-center justify-between gap-2">
      <h3>{t('evaluation.capabilities')}</h3>
      <Dialog>
        <DialogTrigger className="text-xs text-muted-foreground underline underline-offset-4">{t('evaluation.all')}</DialogTrigger>
        <DialogContent className="max-h-[85dvh] overflow-auto">
          <DialogHeader><DialogTitle>{t('evaluation.all')}</DialogTitle></DialogHeader>
          {catalog.isLoading && <p role="status">{t('common.loading')}</p>}
          {catalog.isError && <button type="button" onClick={() => void catalog.refetch()}>{t('evaluation.retry')}</button>}
          {categories.map(group => <div key={group} className="border-t pt-3">
            <h4 className="font-semibold">{t(`evaluation.groups.${group}`)}</h4>
            <ul className="mt-2 flex flex-wrap gap-2 text-sm">
              {Object.entries(catalog.data ?? {}).filter(([, category]) => category === group).map(([item]) =>
                <li key={item} className={cn('rounded-md px-2 py-1', card.capabilities.includes(item) ? 'bg-primary text-primary-foreground' : 'bg-muted')}>{item}</li>)}
            </ul>
          </div>)}
        </DialogContent>
      </Dialog>
    </div>
    <div className="mt-3 flex flex-wrap gap-2">
      {card.capabilities.map(cap => <span key={cap} className="inline-flex flex-wrap items-center gap-2 rounded-md border px-2 py-1 text-xs">
        {catalog.data?.[cap] && <span className="text-muted-foreground">{t(`evaluation.groups.${catalog.data[cap]}`)} ›</span>}
        <strong>{cap}</strong>
      </span>)}
    </div>
  </section>
}

function Position({ card }: { card: Evaluation }) {
  const { t } = useTranslation()
  const [position, setPosition] = useState(card.position)
  const axis = (key: 'horizontal' | 'vertical', i: number) => i < 0 ? '—' : t(`evaluation.${key}.${i}`)
  return <section className="border-t pt-5">
    <div className="mb-5 flex flex-wrap items-center justify-between gap-2">
      <h3>{t('evaluation.position')}</h3>
      <span className="rounded-full bg-muted px-2.5 py-1 text-xs font-medium">{t(`evaluation.quadrants.${card.position}`)}</span>
    </div>
    <div className="evaluation-split">
      <div className="min-w-0">
        <div className="eval-matrix">
          <div className="eval-y">{vertical.map((name,i) => <span key={name} data-current={card.y === i}>{axis('vertical',i)}</span>)}</div>
          <div className="eval-plot">
            {positions.map(key => <button type="button" key={key} aria-pressed={position === key} onClick={() => setPosition(key)}>{t(`evaluation.quadrants.${key}`)}</button>)}
            <div className="eval-dots" aria-hidden>
              {Array.from({ length: 25 }, (_,index) => <i key={index} data-current={index % 5 === card.x && Math.floor(index / 5) === card.y} />)}
            </div>
          </div>
          <div className="eval-x">{horizontal.map((name,i) => <span key={name} data-current={card.x === i}>{axis('horizontal',i)}</span>)}</div>
        </div>
        <p className="mt-4 text-center text-xs font-semibold">{t('evaluation.current')} · {axis('horizontal',card.x)} × {axis('vertical',card.y)}</p>
      </div>
      <div className="space-y-3">
        {[['domain',axis('horizontal',card.x),card.domainReason],['orientation',axis('vertical',card.y),card.orientationReason]].map(([key,score,reason]) =>
          <details key={key} className="group rounded-md border px-3 py-2.5">
            <summary><span className="flex-1">{t(`evaluation.${key}`)}</span><strong>{score}</strong><ChevronDown size={15} aria-hidden /></summary>
            <p className="mt-2 text-sm leading-6 text-muted-foreground">{reason || '—'}</p>
          </details>)}
        <div className="rounded-md bg-muted/60 p-4 text-sm leading-6" aria-live="polite">
          <strong>{t(`evaluation.quadrants.${position}`)}</strong>
          <p className="mt-1 text-muted-foreground">{t(`evaluation.explain.${position}`)}</p>
        </div>
      </div>
    </div>
  </section>
}

export function EvaluationPanel({ card }: { card: Evaluation }) {
  const { t } = useTranslation()
  const supported = systems.filter(system => card.os.includes(system)).length
  const limited = supported < systems.length
  return <div className="evaluation space-y-5">
    <Card className="space-y-5 p-4 sm:p-6">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2 border-b pb-4">
        <h3>{t('evaluation.configuration')}</h3>
        {card.configuredAt
          ? <Readiness value={card.readiness} configuredAt={card.configuredAt} />
          : <p className="text-sm text-muted-foreground">{t(`evaluation.hint.${card.readiness}`)}</p>}
      </div>
      <div className="evaluation-split">
        <section>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3>{t('evaluation.systems')}</h3>
            <span className={cn('text-xs',limited ? colors[2] : 'text-muted-foreground')}>{supported}/6 · {t(limited ? 'evaluation.limited' : 'evaluation.unrestricted')}</span>
          </div>
          <ul className="mt-3 flex flex-wrap gap-2 text-xs">
            {systems.map((system,i) => {
              const active = card.os.includes(system)
              const Icon = active ? Check : Minus
              return <li key={system} className={cn('inline-flex items-center gap-1 rounded-full px-2 py-1',active ? 'bg-emerald-500/10 text-emerald-800 dark:text-emerald-300' : 'bg-muted text-muted-foreground')}>
                <Icon aria-hidden size={13}/><span className="sr-only">{t(active ? 'evaluation.supported' : 'evaluation.unspecified')}</span>{osNames[i]}
              </li>
            })}
          </ul>
        </section>
        <Capabilities card={card} />
      </div>
      <Position card={card}/>
    </Card>
    <Card className="p-4 sm:p-6">
      <div className="mb-4 flex items-center justify-between">
        <h3>{t('evaluation.quality')}</h3>
        <Dialog>
          <DialogTrigger className="text-xs text-muted-foreground underline underline-offset-4">{t('evaluation.rubric')}</DialogTrigger>
          <DialogContent>
            <DialogHeader><DialogTitle>{t('evaluation.rubric')}</DialogTitle></DialogHeader>
            {['Good','Average','Poor'].map((key,i) => <p key={key}><strong className={colors[3-i]}>{key} · {3-i}/3</strong>{' '}{t(`evaluation.scores.${key}`)}</p>)}
          </DialogContent>
        </Dialog>
      </div>
      <p className="mb-4 text-sm leading-6 text-muted-foreground">{t('evaluation.separate')}</p>
      <div className="eval-quality">{card.quality.map(item =>
        <details key={item.field} className="rounded-md border p-3">
          <summary>
            <span className="flex-1">{t(`evaluation.${item.field}`)}</span>
            <ChevronDown aria-hidden size={15}/>
            <strong className={colors[item.score]}>{item.score ? `${item.level} · ${item.score}/3` : '—'}</strong>
          </summary>
          <p className="mt-3 text-sm leading-6 text-muted-foreground">{item.reason || '—'}</p>
        </details>)}</div>
    </Card>
    <details className="rounded-lg border px-4 py-3">
      <summary className="justify-between">{t('evaluation.origin')}<ChevronDown size={16} aria-hidden /></summary>
      <dl className="mt-3 grid gap-2 text-sm sm:grid-cols-[auto_1fr]">
        {(['name','author','description','key','source','updated','evaluated','generated'] as const).map(field =>
          <div className="contents" key={field}><dt className="text-muted-foreground">{t(`evaluation.${field}`)}</dt><dd>{card[field] || '—'}</dd></div>)}
      </dl>
    </details>
  </div>
}
