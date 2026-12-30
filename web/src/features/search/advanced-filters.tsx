import { useState, type ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Check, Compass, ListChecks, Search, Shapes, SlidersHorizontal, X } from 'lucide-react'
import { fetchJson } from '@/api/client'
import type { LabelItem } from '@/api/types'
import { horizontal, qualityFields, vertical } from '@/features/skill/evaluation'
import { cn } from '@/shared/lib/utils'
import { Button } from '@/shared/ui/button'
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogTitle, DialogTrigger } from '@/shared/ui/dialog'
import { Input } from '@/shared/ui/input'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import { coverageOptions, grades, supportedSystems, toggle, toggleSystem, withGrade, withOperatingSystem, type Dimension, type GradeRule, type SkillFilters } from './skill-filters'

type Props = { labels: LabelItem[]; value: SkillFilters; onChange: (filters: SkillFilters) => void }
const axes = { domain: horizontal, orientation: vertical }
const tabNames = ['ability', 'profile', 'quality'] as const
const icons = { ability: Shapes, profile: Compass, quality: ListChecks }

function Choice({ active, onClick, children, className }: {
  active: boolean; onClick: () => void; children: ReactNode; className?: string
}) {
  return <button type="button" aria-pressed={active} onClick={onClick}
    className={cn('inline-flex min-h-8 items-center justify-center gap-1 rounded-lg border border-border px-2.5 py-1.5 text-[13px] leading-tight transition-colors hover:border-primary/50 hover:bg-accent/50 focus-visible:outline focus-visible:outline-2 focus-visible:outline-ring',
      active && 'border-primary/40 bg-primary/10 font-medium text-primary hover:bg-primary/15', className)}>
    {active && <Check className="size-3.5 shrink-0" aria-hidden="true" />}{children}
  </button>
}

function count(value: SkillFilters) {
  const ability = (value.labels?.length ?? 0) + (value.capabilities?.length ?? 0)
  const profile = Number(!!value.ootb) + (value.os?.length ?? 0) + (value.supportedOs?.length ?? 0) + (value.domain?.length ?? 0) + (value.orientation?.length ?? 0)
  const quality = Object.keys(value.quality ?? {}).length
  return { ability, profile, quality, total: ability + profile + quality }
}

function Abilities({ labels, value, onChange }: Props) {
  const { t } = useTranslation()
  const [query, setQuery] = useState('')
  const dictionary = useQuery({
    queryKey: ['labels', 'capabilities'],
    queryFn: () => fetchJson<Record<string, string>>('/api/web/labels/capabilities'),
    staleTime: 300_000,
  })
  const term = query.trim().toLocaleLowerCase()
  const rows = labels.map(label => {
    const match = (label.displayName + ' ' + label.slug).toLocaleLowerCase().includes(term)
    const names = Object.entries(dictionary.data ?? {}).filter(([name, group]) =>
      group === label.slug && (match || name.toLocaleLowerCase().includes(term))).map(([name]) => name)
    return { label, names, match }
  }).filter(row => row.match || row.names.length)
  return <>
    <p className="text-sm leading-relaxed text-muted-foreground">{t('search.advanced.any')}</p>
    <div className="relative my-3">
      <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden="true" />
      <Input type="search" className="h-9 pl-9" aria-label={t('search.advanced.find')} placeholder={t('search.advanced.find')}
        value={query} onChange={e => setQuery(e.target.value)} />
    </div>
    {dictionary.isLoading && <p role="status">{t('common.loading')}</p>}
    {dictionary.isError && <Button variant="outline" size="sm" onClick={() => void dictionary.refetch()}>{t('search.source.retry')}</Button>}
    {!rows.length && !dictionary.isLoading && <p className="py-5 text-center text-sm text-muted-foreground">{t('search.market.noLabels')}</p>}
    <div className="divide-y divide-border">
      {rows.map(({ label, names }) => <div key={label.slug} className="grid items-start gap-2 py-3 sm:grid-cols-[9.5rem_minmax(0,1fr)] sm:gap-4">
        <Choice className="justify-self-start border-transparent bg-secondary/60 font-semibold aria-pressed:border-primary/40 aria-pressed:bg-primary/10"
          active={!!value.labels?.includes(label.slug)} onClick={() => onChange({ ...value, labels: toggle(value.labels, label.slug) })}>
          {label.displayName}
        </Choice>
        <div role="group" aria-label={label.displayName} className="flex flex-wrap gap-1.5">
          {names.map(name => <Choice key={name} active={!!value.capabilities?.includes(name)}
            onClick={() => onChange({ ...value, capabilities: toggle(value.capabilities, name) })}>{name}</Choice>)}
        </div>
      </div>)}
    </div>
  </>
}

function Profile({ value, onChange }: Omit<Props, 'labels'>) {
  const { t } = useTranslation()
  return <div className="space-y-5">
    <p className="text-sm leading-relaxed text-muted-foreground">{t('search.advanced.profileHelp')}</p>
    <fieldset>
      <legend className="mb-2 text-sm font-semibold">{t('evaluation.configuration')}</legend>
      <div className="flex flex-wrap gap-2">
        {(['yes', 'no'] as const).map(v => <Choice key={v} active={value.ootb === v}
          onClick={() => onChange({ ...value, ootb: value.ootb === v ? undefined : v })}>{t('evaluation.' + v)}</Choice>)}
      </div>
    </fieldset>
    <fieldset>
      <legend className="mb-2 text-sm font-semibold">{t('search.advanced.coverage')}</legend>
      <div className="flex flex-wrap gap-2">
        <Choice active={!value.os?.length} onClick={() => onChange(withOperatingSystem(value))}>{t('search.advanced.allSystems')}</Choice>
        {coverageOptions.map(range => {
          const selected = !!value.os?.includes(range)
          return <label key={range} className={cn(
            'inline-flex min-h-8 cursor-pointer items-center gap-2 rounded-lg border px-2.5 py-1.5 text-[13px] leading-tight transition-colors hover:border-primary/50 has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-ring',
            selected ? 'border-primary/40 bg-primary/10 font-medium' : 'border-border'
          )}>
            <input type="checkbox" className="size-4 shrink-0 cursor-pointer accent-primary" checked={selected}
              onChange={() => onChange(withOperatingSystem(value, toggle(value.os, range)))} />
            {t('search.advanced.' + range)}
          </label>
        })}
      </div>
      {value.os?.includes('nonUniversal') ? (
        <fieldset className="mt-3 min-w-0 rounded-xl border border-border bg-secondary/35 px-3 pb-3 pt-1.5 sm:px-4">
          <legend className="px-1 text-sm font-medium">{t('search.advanced.systemSelection')}</legend>
          <p className="mb-3 text-xs leading-relaxed text-muted-foreground">{t(value.os.includes('universal') ? 'search.advanced.unionRule' : 'search.advanced.systemRule')}</p>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
            {supportedSystems.map(system => {
              const selected = !!value.supportedOs?.includes(system)
              return <label key={system} className={cn(
                'flex min-h-10 cursor-pointer items-center gap-2 rounded-lg border bg-background px-2 py-2 text-[13px] transition-colors hover:border-primary/50 has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-ring sm:px-3',
                selected ? 'border-primary/45 bg-primary/5 font-medium' : 'border-border'
              )}>
                <input type="checkbox" className="size-4 shrink-0 cursor-pointer rounded accent-primary"
                  checked={selected} onChange={() => onChange(toggleSystem(value, system))} />
                <span className="min-w-0 [overflow-wrap:anywhere]">{t('search.advanced.systemNames.' + system)}</span>
              </label>
            })}
          </div>
        </fieldset>
      ) : <p className="mt-2 text-xs leading-relaxed text-muted-foreground">{t('search.advanced.osHelp')}</p>}
    </fieldset>
    {(['domain', 'orientation'] as const).map(axis => <fieldset key={axis}>
      <legend className="mb-2 text-sm font-semibold">{t('evaluation.' + axis)}</legend>
      <div className="flex flex-wrap gap-2">
        {axes[axis].map((v, i) => <Choice key={v} active={!!(value[axis] as string[] | undefined)?.includes(v)}
          onClick={() => onChange({ ...value, [axis]: toggle<string>(value[axis], v) })}>
          {t('evaluation.' + (axis === 'domain' ? 'horizontal.' : 'vertical.') + i)}
        </Choice>)}
      </div>
    </fieldset>)}
  </div>
}

function GradeRow({ field, rule, onChange }: { field: Dimension; rule?: GradeRule; onChange: (rule?: GradeRule) => void }) {
  const { t } = useTranslation()
  const [exact, setExact] = useState(!!rule?.in)
  const changeMode = (next: boolean) => {
    if (next === exact) return
    setExact(next)
    if (next && rule?.min) onChange({ in: [rule.min] })
    if (!next && rule?.in) onChange({ min: grades.find(grade => rule.in?.includes(grade)) })
  }
  return <div role="group" aria-label={t('evaluation.' + field)}
    className="grid grid-cols-[1fr_auto] items-center gap-2.5 py-3 sm:grid-cols-[minmax(0,1fr)_auto_minmax(0,1.85fr)] sm:gap-4 sm:py-4">
    <span className="text-sm font-semibold">{t('evaluation.' + field)}</span>
    <div className="inline-flex rounded-lg bg-secondary/70 p-0.5">
      {(['min', 'in'] as const).map(op => <button type="button" key={op} aria-pressed={exact === (op === 'in')}
        onClick={() => changeMode(op === 'in')}
        className="rounded-md px-2 py-1.5 text-xs text-muted-foreground aria-pressed:bg-card aria-pressed:font-medium aria-pressed:text-foreground aria-pressed:shadow-sm">
        {t('search.advanced.' + op)}
      </button>)}
    </div>
    <div className="col-span-2 grid grid-cols-3 gap-1.5 sm:col-span-1">
      {grades.map(grade => <Choice key={grade} className="px-1" active={rule?.min === grade || !!rule?.in?.includes(grade)}
        onClick={() => onChange(exact ? { in: toggle(rule?.in, grade) } : rule?.min === grade ? undefined : { min: grade })}>
        {grade}
      </Choice>)}
    </div>
  </div>
}

export function AdvancedFilters({ value, labels, onChange }: Props) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  const [draft, setDraft] = useState(value)
  const [revision, setRevision] = useState(0)
  const counts = count(draft)
  const conflict = draft.supportedOs?.length === supportedSystems.length
  const applied = count(value).total
  const panel = 'min-h-0 overflow-y-auto overscroll-contain px-4 py-4 sm:px-6'
  return <Dialog open={open} onOpenChange={next => { if (next) setDraft(value); setOpen(next) }}>
    <DialogTrigger asChild>
      <Button variant={applied ? 'soft' : 'outline'} size="sm" className="h-9 shrink-0 gap-2" data-analytics-id="search.filters.open">
        <SlidersHorizontal className="size-4" aria-hidden="true" />{t('search.advanced.title')}
        {!!applied && <span className="rounded-md bg-primary px-1.5 py-0.5 text-xs tabular-nums text-primary-foreground">{applied}</span>}
      </Button>
    </DialogTrigger>
    <DialogContent className="grid h-[min(92dvh,48rem)] w-[min(calc(100vw-1rem),48rem)] grid-rows-[auto_minmax(0,1fr)_auto] gap-0 overflow-hidden p-0">
      <div className="px-4 pb-2 pt-5 sm:px-6">
        <DialogTitle className="pr-8">{t('search.advanced.title')}</DialogTitle>
        <DialogDescription className="mt-1.5 text-xs leading-relaxed">{t('search.advanced.hint')}</DialogDescription>
      </div>
      <Tabs defaultValue="ability" className="grid min-h-0 grid-rows-[auto_minmax(0,1fr)]">
        <TabsList className="grid grid-cols-3 gap-0 px-2 sm:px-6" aria-label={t('search.advanced.title')}>
          {tabNames.map(tab => {
            const Icon = icons[tab]
            return <TabsTrigger key={tab} value={tab} className="min-w-0 justify-center gap-1 whitespace-normal px-0 text-center text-xs sm:gap-1.5 sm:text-sm">
              <Icon aria-hidden="true" className="hidden size-4 sm:block" />{t('search.advanced.' + tab)}
              {!!counts[tab] && <span className="text-xs tabular-nums text-primary">{counts[tab]}</span>}
            </TabsTrigger>
          })}
        </TabsList>
        <TabsContent value="ability" className={panel}><Abilities value={draft} labels={labels} onChange={setDraft} /></TabsContent>
        <TabsContent value="profile" className={panel}><Profile value={draft} onChange={setDraft} /></TabsContent>
        <TabsContent value="quality" className={panel}>
          <p className="mb-2 text-sm leading-relaxed text-muted-foreground">{t('search.advanced.qualityHelp')}</p>
          <div key={revision} className="divide-y divide-border">
            {qualityFields.map(field => <GradeRow key={field} field={field} rule={draft.quality?.[field]}
              onChange={rule => setDraft(withGrade(draft, field, rule))} />)}
          </div>
          <p className="mt-3 text-xs leading-relaxed text-muted-foreground">{t('evaluation.separate')}</p>
        </TabsContent>
      </Tabs>
      <div className="flex flex-wrap items-center justify-end gap-2 border-t border-border px-3 py-3 sm:px-6 sm:py-4">
        {conflict && <div role="alert" className="flex w-full flex-wrap items-center justify-between gap-2 rounded-lg bg-secondary px-3 py-2 text-sm">
          <span>{t('search.advanced.systemConflict')}</span>
          <Button variant="outline" size="sm" onClick={() => setDraft(withOperatingSystem(draft, ['universal']))}>
            {t('search.advanced.useUniversal')}
          </Button>
        </div>}
        <Button variant="ghost" size="sm" className="mr-auto" onClick={() => { setDraft({}); setRevision(n => n + 1) }}>{t('search.advanced.clear')}</Button>
        <DialogClose asChild><Button variant="outline" size="sm">{t('search.market.cancel')}</Button></DialogClose>
        <Button size="sm" data-analytics-id="search.filters.apply" disabled={conflict} onClick={() => { onChange(draft); setOpen(false) }}>
          {t('search.market.apply')}{!!counts.total && ' (' + counts.total + ')'}
        </Button>
      </div>
    </DialogContent>
  </Dialog>
}

export function ActiveFilters({ value, labels, onChange }: Props) {
  const { t } = useTranslation()
  if (!count(value).total) return null
  const chip = (key: string, name: string, next: SkillFilters) =>
    <button key={key} type="button" aria-label={t('search.advanced.remove', { name })} onClick={() => onChange(next)}
      className="inline-flex max-w-full items-center gap-1.5 rounded-md bg-primary/10 px-2.5 py-1.5 text-xs text-primary hover:bg-primary/15">
      <span className="truncate">{name}</span><X className="size-3.5 shrink-0" aria-hidden="true" />
    </button>
  return <div className="mt-3 flex flex-wrap items-center gap-1.5 border-t border-dashed border-border pt-3">
    {value.labels?.map(slug => chip('label-' + slug, labels.find(l => l.slug === slug)?.displayName ?? slug,
      { ...value, labels: toggle(value.labels, slug) }))}
    {value.capabilities?.map(name => chip('cap-' + name, name, { ...value, capabilities: toggle(value.capabilities, name) }))}
    {value.ootb && chip('ootb', t('evaluation.' + value.ootb), { ...value, ootb: undefined })}
    {value.os?.map(range => chip('os-' + range, t('search.advanced.' + range),
      withOperatingSystem(value, toggle(value.os, range))))}
    {value.supportedOs?.map(system => chip('os-' + system, t('search.advanced.systemNames.' + system), toggleSystem(value, system)))}
    {(['domain', 'orientation'] as const).map(axis => value[axis]?.map(v => chip(axis + v, t('evaluation.' + axis) + ' · ' +
      t('evaluation.' + (axis === 'domain' ? 'horizontal.' : 'vertical.') + axes[axis].indexOf(v)),
      { ...value, [axis]: toggle<string>(value[axis], v) })))}
    {qualityFields.map(field => {
      const rule = value.quality?.[field]
      return rule && chip(field, t('evaluation.' + field) + (rule.min ? ' ≥ ' + rule.min : ' · ' + rule.in?.join(' / ')), withGrade(value, field))
    })}
    <Button variant="ghost" size="sm" className="h-7 px-2 text-xs text-muted-foreground" onClick={() => onChange({})}>{t('search.advanced.clear')}</Button>
  </div>
}
