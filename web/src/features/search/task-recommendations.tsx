import { DiscoveryEvaluation } from './discovery-evaluation'
import { Link } from '@tanstack/react-router'
import { ArrowUpRight, CornerDownRight, Layers } from 'lucide-react'
import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { components } from '@/api/generated/schema'

type Item = components['schemas']['SkillDiscoveryItem']
type Recommendation = components['schemas']['SkillDiscoveryRecommendation']
type Match = components['schemas']['SkillDiscoveryStepMatch']
type Entry = { item: Item, position: number, matches: Map<number, Match>, owner: number }
type Row = { entry: Entry, match: Match, primary: boolean }
type Props = {
  items: Item[]
  steps: string[]
  recommendation?: Recommendation
  returnTo: string
  showMore: boolean
}

export function coordinate(item: Item) {
  return item.namespace + '/' + item.slug + '@' + item.latestVersion
}

export function SkillDetails({ item, returnTo, fitReason, grouped }: {
  item: Item, returnTo: string, fitReason: string, grouped?: boolean
}) {
  return <div className="grid min-w-0 gap-1.5 sm:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] sm:gap-5">
    <div className="min-w-0">
      <Link to="/space/$namespace/$slug" params={{ namespace: item.namespace, slug: item.slug }} search={{ version: item.latestVersion, returnTo }}
        className="inline-flex max-w-full items-start gap-1.5 font-medium text-primary underline-offset-4 hover:underline">
        <span className="min-w-0 break-words">{item.displayName || item.slug}</span><ArrowUpRight aria-hidden="true" className="mt-1 size-4 shrink-0" />
      </Link>
      <p className="mt-0.5 break-words text-xs text-muted-foreground">{coordinate(item)}</p>
    </div>
    <div className="min-w-0 break-words text-sm">
      {item.summary && !fitReason.includes(item.summary) && <p className={grouped ? 'mb-1 line-clamp-2' : 'mb-0.5'}>{item.summary}</p>}
      <p className="text-muted-foreground">{fitReason}</p>
      <DiscoveryEvaluation item={item} />
    </div>
  </div>
}

function stepNumbers(ids: number[], language?: string) {
  return ids.join(language?.startsWith('zh') ? '、' : ', ')
}

function collect(items: Item[], steps: string[], recommendation?: Recommendation) {
  const unique = new Map<string, Entry>()
  // Server positions refer to the entire sequence, including any repeated versions.
  const sequence = items.map((item, index) => {
    const key = coordinate(item)
    const entry = unique.get(key) ?? { item, position: index + 1, matches: new Map<number, Match>(), owner: 0 }
    unique.set(key, entry)
    const matches = item.stepMatches ?? item.stepIds?.map(stepId => ({ stepId, score: 0, specialist: false, fitReason: item.fitReason })) ?? []
    for (const match of matches) {
      if (match.stepId < 1 || match.stepId > steps.length) continue
      if ((entry.matches.get(match.stepId)?.score ?? -1) < match.score) entry.matches.set(match.stepId, match)
    }
    return entry
  })
  const entries = [...unique.values()]
  const minimum = new Map<Entry, number[]>()
  const groups = steps.map((step, index) => {
    const id = index + 1
    const choice = sequence[(recommendation?.primary[index] ?? 0) - 1]
    const selected = sequence[(recommendation?.minimum[index] ?? 0) - 1]
    if (selected?.matches.has(id)) minimum.set(selected, [...(minimum.get(selected) ?? []), id])
    const rows = entries.flatMap(entry => {
      const match = entry.matches.get(id)
      return match ? [{ entry, match, primary: entry === choice }] : []
    })
    rows.sort((a, b) => Number(b.primary) - Number(a.primary) || b.match.score - a.match.score
      || Number(b.match.specialist) - Number(a.match.specialist))
    return { step, id, rows }
  })
  // Prefer the best step where the skill is the primary choice. Keep other steps compact.
  for (const entry of entries) {
    const matches = [...entry.matches.values()].sort((a, b) => b.score - a.score || a.stepId - b.stepId)
    const primary = matches.find(m => sequence[(recommendation?.primary[m.stepId - 1] ?? 0) - 1] === entry)
    entry.owner = primary?.stepId ?? matches[0]?.stepId ?? 0
  }
  return { groups, minimum, total: entries.length, shared: entries.filter(e => e.matches.size > 1).length }
}

const cardId = (entry: Entry) => 'discovery-skill-' + entry.position

function focusCard(entry: Entry) {
  const card = document.getElementById(cardId(entry))
  card?.focus({ preventScroll: true })
  card?.scrollIntoView({ block: 'center' })
}

export function TaskRecommendations({ items, steps, recommendation, returnTo, showMore }: Props) {
  const { t, i18n } = useTranslation()
  const { groups, minimum, total, shared } = collect(items, steps, recommendation)
  const covered = groups.filter(g => g.rows.length).length
  return <div className="min-w-0 space-y-4">
    <div className="rounded-lg border border-primary/20 bg-primary/[0.035] px-3 py-3 sm:px-4">
      <div role="status" className="flex flex-wrap items-baseline gap-x-4 gap-y-1 text-sm">
        <span className="font-semibold">{t('search.discovery.coverage', { covered, total: steps.length })}</span>
        <span className="text-muted-foreground">{t('search.discovery.inventory', { total, shared })}</span>
      </div>
      {minimum.size > 0 && <div className="mt-3 border-t border-primary/15 pt-3">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <p className="flex items-center gap-2 text-sm font-semibold">
            <Layers aria-hidden="true" className="size-4 text-primary" />
            {t('search.discovery.minimum', { total: minimum.size })}
          </p>
          <p className="text-xs text-muted-foreground">{t('search.discovery.minimumHint')}</p>
        </div>
        <div className="mt-2 flex flex-wrap gap-2">
          {[...minimum].map(([entry, ids]) => <button key={entry.position} type="button" aria-controls={cardId(entry)}
            title={coordinate(entry.item)} onClick={() => focusCard(entry)}
            className="inline-flex min-w-0 max-w-full flex-wrap items-baseline gap-x-2 rounded-md border border-primary/25 bg-card px-2.5 py-1.5 text-left text-sm hover:border-primary focus-visible:ring-2 focus-visible:ring-ring">
            <span className="break-words font-medium text-primary">{entry.item.displayName || entry.item.slug}</span>
            <span className="text-xs text-muted-foreground">{t('search.discovery.stepNumbers', { steps: stepNumbers(ids, i18n?.language) })}</span>
          </button>)}
        </div>
      </div>}
    </div>
    {groups.map(({ step, id, rows }) => <section key={id} className="min-w-0">
      <h3 className="flex items-baseline gap-2 break-words rounded-md bg-secondary/60 px-3 py-2 text-sm font-semibold">
        <span className="shrink-0 font-mono text-muted-foreground">{String(id).padStart(2, '0')}</span>
        <span className="min-w-0">{step}</span>
      </h3>
      {rows.length ? <ul className="divide-y divide-border">{rows.map(row => (
          <StepRow key={row.entry.position} row={row} returnTo={returnTo} />
        ))}</ul> : <p className="px-3 py-2 text-sm text-muted-foreground">
        {t(showMore ? 'search.discovery.uncovered' : 'search.discovery.noStepMatch')}
      </p>}
    </section>)}
  </div>
}

function StepRow({ row, returnTo }: { row: Row, returnTo: string }) {
  const { t, i18n } = useTranslation()
  const { entry, match, primary } = row
  const id = match.stepId
  const evidenceId = useId()
  const [expanded, setExpanded] = useState(false)
  const full = entry.owner === id
  const others = [...entry.matches.keys()].filter(stepId => stepId !== id).sort((a, b) => a - b)
  return <li id={full ? cardId(entry) : undefined} tabIndex={full ? -1 : undefined}
    className={full ? 'min-w-0 scroll-mt-24 rounded-md px-3 py-3 focus:outline-none focus:ring-2 focus:ring-ring' : 'min-w-0 px-3 py-2'}>
    <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
      {primary && <span className="rounded bg-primary/10 px-1.5 py-0.5 font-semibold text-primary">{t('search.discovery.primary')}</span>}
      {match.specialist && <span className="font-medium text-foreground">{t('search.discovery.specialist')}</span>}
      {match.score > 0 && <span className="tabular-nums" title={t('search.discovery.scoreHint')}>{t('search.discovery.score', { score: match.score })}</span>}
      {full && others.length > 0 && <span>{t('search.discovery.alsoMatches', { steps: stepNumbers(others, i18n?.language) })}</span>}
      {!full && <button type="button" aria-controls={cardId(entry)} onClick={() => focusCard(entry)}
        className="inline-flex min-w-0 max-w-full items-baseline gap-1.5 text-left font-medium text-primary underline-offset-4 hover:underline">
        <CornerDownRight aria-hidden="true" className="size-3.5 shrink-0 self-center" />
        <span className="break-words">{t('search.discovery.reuse', { name: entry.item.displayName || entry.item.slug, step: entry.owner })}</span>
      </button>}
      {!full && <button type="button" aria-expanded={expanded} aria-controls={evidenceId} onClick={() => setExpanded(value => !value)}
        className="shrink-0 py-1 underline underline-offset-4 hover:text-foreground sm:ml-auto">
        {t(expanded ? 'search.discovery.hideEvidence' : 'search.discovery.showEvidence')}
      </button>}
    </div>
    {full ? <div className="mt-1.5"><SkillDetails item={entry.item} returnTo={returnTo} fitReason={match.fitReason} grouped /></div>
      : <p id={evidenceId} hidden={!expanded} className="mt-1 break-words text-xs leading-relaxed text-muted-foreground">{match.fitReason}</p>}
  </li>
}
