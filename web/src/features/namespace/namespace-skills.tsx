import { useVisibleLabels } from '@/shared/hooks/use-label-queries'
import { Button } from '@/shared/ui/button'
import { useState, useEffect } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { NamespaceHeader } from '@/features/namespace/namespace-header'
import { SkillCard } from '@/features/skill/skill-card'
import { SkeletonList } from '@/shared/components/skeleton-loader'
import { EmptyState } from '@/shared/components/empty-state'
import { Pagination } from '@/shared/components/pagination'
import { useSearchSkills } from '@/shared/hooks/use-skill-queries'
import { useNamespaceDetail } from '@/shared/hooks/use-namespace-queries'

const PAGE_SIZE = 20

export function NamespaceSkills({ namespace, showHeader = true }: { namespace: string; showHeader?: boolean }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { data: categories } = useVisibleLabels()
  const [category, setCategory] = useState('')
  const [page, setPage] = useState(0)

  // Reset page when namespace changes
  useEffect(() => {
    setPage(0)
    setCategory('')
  }, [namespace])

  const { data: namespaceData, isLoading: isLoadingNamespace } = useNamespaceDetail(namespace)
  const { data: skillsData, isLoading: isLoadingSkills } = useSearchSkills({
    namespace,
    label: category || undefined,
    page,
    size: PAGE_SIZE,
  })

  const totalPages = skillsData ? Math.max(Math.ceil(skillsData.total / skillsData.size), 1) : 1

  const handleSkillClick = (slug: string) => {
    navigate({ to: `/space/${namespace}/${encodeURIComponent(slug)}` })
  }

  if (isLoadingNamespace) {
    return (
      <div className="space-y-6 animate-fade-up">
        <div className="h-12 w-48 animate-shimmer rounded-lg" />
        <div className="h-6 w-96 animate-shimmer rounded-md" />
      </div>
    )
  }

  if (!namespaceData) {
    return <EmptyState title={t('namespace.notFound')} />
  }

  return (
    <div className="space-y-8 animate-fade-up">
      {showHeader ? <NamespaceHeader namespace={namespaceData} /> : null}

      <div className="space-y-6">
        <h2 className="text-2xl font-bold font-heading">{t('namespace.skillList')} <span className="ml-2 font-mono text-base font-normal text-muted-foreground">{skillsData?.total}</span></h2>
        {categories?.length ? <div role="group" aria-label={t('evaluation.capabilities')} className="flex flex-wrap gap-2">
          {[{slug: '',displayName:t('evaluation.any')},...categories].map(item =>
            <Button type="button" key={item.slug} size="sm" variant={category === item.slug ? 'default' : 'outline'}
              aria-pressed={category === item.slug} onClick={() => { setCategory(item.slug); setPage(0) }}>
              {item.displayName}
            </Button>)}
        </div> : null}
        {isLoadingSkills ? (
          <SkeletonList count={6} />
        ) : skillsData && skillsData.items.length > 0 ? (
          <>
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-5">
              {skillsData.items.map((skill, idx) => (
                <div key={skill.id} className={`relative animate-fade-up delay-${Math.min(idx + 1, 6)}`}>
                  <SkillCard analyticsId="skill.card.open"
                    skill={skill}
                    onClick={() => handleSkillClick(skill.slug)}
                  />
                </div>
              ))}
            </div>

            {skillsData.total > PAGE_SIZE ? (
              <Pagination analyticsId="namespace.skill.paginate" page={page} totalPages={totalPages} onPageChange={setPage} />
            ) : null}
          </>
        ) : (
          <EmptyState
            title={t('namespace.emptyTitle')}
            description={t('namespace.emptyDescription')}
          />
        )}
      </div>
    </div>
  )
}
