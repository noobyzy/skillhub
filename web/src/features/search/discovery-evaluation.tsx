import { useTranslation } from 'react-i18next'
import { ChevronRight, Download } from 'lucide-react'
import type { components } from '@/api/generated/schema'
import { horizontal, qualityFields, vertical } from '@/features/skill/evaluation'

export function DiscoveryEvaluation({ item }: { item: components['schemas']['SkillDiscoveryItem'] }) {
  const { t } = useTranslation()
  const { evaluation, metadata, labels, download } = item
  if (!evaluation) return null
  const context = [
    ...labels.map(label => label.displayName),
    ...evaluation.capabilities,
    evaluation.ootb && t('evaluation.' + evaluation.ootb),
    evaluation.os && t('search.advanced.' + evaluation.os),
  ].filter(Boolean)
  const position = [
    evaluation.domain && t('evaluation.horizontal.' + horizontal.indexOf(evaluation.domain)),
    evaluation.orientation && t('evaluation.vertical.' + vertical.indexOf(evaluation.orientation)),
  ].filter(Boolean)
  return <details className="group mt-2 text-xs">
    <summary className="flex min-h-6 cursor-pointer list-none items-center gap-1 text-muted-foreground hover:text-primary [&::-webkit-details-marker]:hidden">
      <ChevronRight className="size-3.5 shrink-0 transition-transform group-open:rotate-90" aria-hidden="true" />
      <span className="shrink-0 font-medium">{t('evaluation.tab')}</span>
      <span className="ml-1 truncate group-open:hidden">{context.join(' · ')}</span>
    </summary>
    <div className="mt-1 space-y-2 border-l-2 border-primary/20 py-1 pl-3 leading-relaxed">
      {!!context.length && <p>{context.join(' · ')}</p>}
      {!!evaluation.supportedOs?.length && <div className="flex flex-wrap items-center gap-1.5">
        <span className="text-muted-foreground">{t('evaluation.systems')}</span>
        {evaluation.supportedOs.map(system => <span key={system} className="rounded-md border border-border bg-secondary/60 px-2 py-0.5">
          {t('search.advanced.systemNames.' + system)}
        </span>)}
      </div>}
      {!!position.length && <p>{t('evaluation.position')} · {position.join(' / ')}</p>}
      <dl className="flex flex-wrap gap-x-4 gap-y-1">
        {qualityFields.map(field => <div key={field} className="flex gap-1">
          <dt className="text-muted-foreground">{t('evaluation.' + field)}</dt><dd>{evaluation.quality[field] ?? '—'}</dd>
        </div>)}
      </dl>
      {metadata.name && <p className="break-all font-mono">{metadata.name}</p>}
      {metadata.description && <p className="break-words text-muted-foreground">{metadata.description}</p>}
      {download.url && <a href={download.url} className="inline-flex items-center gap-1 text-primary hover:underline">
        <Download className="size-3.5" aria-hidden="true" />{t('search.advanced.download')} · {item.latestVersion}
      </a>}
    </div>
  </details>
}
