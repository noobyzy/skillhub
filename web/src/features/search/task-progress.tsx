import { useEffect, useState } from 'react'
import { Check, Loader2 } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { discoveryStages, type DiscoveryProgress } from '@/api/discovery-progress'
import { cn } from '@/shared/lib/utils'

const labels = {
  PLANNING: 'search.discovery.planning',
  RETRIEVING: 'search.discovery.retrieving',
  SELECTING: 'search.discovery.selecting',
  ASSEMBLING: 'search.discovery.assembling',
} as const

function ElapsedTime() {
  const { t } = useTranslation()
  const [seconds, setSeconds] = useState(0)
  useEffect(() => {
    const start = performance.now()
    const timer = window.setInterval(() => setSeconds(Math.floor((performance.now() - start) / 1000)), 1000)
    return () => window.clearInterval(timer)
  }, [])
  return <span className="shrink-0 text-xs tabular-nums text-muted-foreground">{t('search.discovery.elapsed', { seconds })}</span>
}

export function TaskProgress({ progress }: { progress?: DiscoveryProgress }) {
  const { t } = useTranslation()
  const current = progress ? discoveryStages.indexOf(progress.stage) : -1
  return <div className="mt-3 rounded-lg border border-primary/20 bg-primary/[0.035] p-3 sm:p-4">
    <div className="flex items-start justify-between gap-3">
      <div role="status" aria-atomic="true" className="flex items-center gap-2 text-sm font-semibold">
        <Loader2 aria-hidden="true" className="size-4 shrink-0 text-primary motion-safe:animate-spin" />
        {progress ? t('search.discovery.stageStatus', {
          current: current + 1, total: discoveryStages.length, stage: t(labels[progress.stage]),
        }) : t('search.discovery.loading')}
      </div>
      <ElapsedTime />
    </div>
    <ol className="mt-3 grid grid-cols-2 gap-2 sm:grid-cols-4">
      {discoveryStages.map((stage, index) => <li key={stage} aria-current={index === current ? 'step' : undefined}
        className={cn('flex items-center gap-1.5 border-t-2 pt-2 text-xs',
          index <= current ? 'border-primary text-foreground' : 'border-border text-muted-foreground',
          index === current && 'font-semibold')}>
        {index < current ? <Check className="size-3.5 shrink-0 text-primary" aria-hidden="true" />
          : <span className="font-mono tabular-nums" aria-hidden="true">{String(index + 1).padStart(2, '0')}</span>}
        {t(labels[stage])}
      </li>)}
    </ol>
    {progress && progress.steps.length > 0 && <div className="mt-4 border-t border-border pt-3">
      <p className="text-xs font-medium text-muted-foreground">{t('search.discovery.plannedSteps', { total: progress.steps.length })}</p>
      <ol className="mt-2 space-y-1.5 text-sm">{progress.steps.map((step, index) => (
        <li className="flex items-baseline gap-2" key={index}>
          <span className="shrink-0 font-mono text-xs text-muted-foreground">{String(index + 1).padStart(2, '0')}</span>
          <span className="min-w-0 break-words">{step}</span>
        </li>
      ))}</ol>
    </div>}
  </div>
}
