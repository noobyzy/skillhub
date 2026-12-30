import { useState } from 'react'
import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { ArrowUpRight, X } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { discoverSkills } from '@/api/client'
import type { DiscoveryProgress } from '@/api/discovery-progress'
import { TaskProgress } from './task-progress'
import type { SkillFilters } from './skill-filters'
import type { SkillSource } from '@/api/types'
import { Button } from '@/shared/ui/button'
import { toRouterPath } from '@/shared/lib/base-path'
import { ApiError } from '@/shared/lib/api-error'
import { coordinate, SkillDetails, TaskRecommendations } from './task-recommendations'

interface Props {
  method?: 'direct' | 'auto' | 'manual'
  task: string
  run: number
  viewer: string | null
  signedIn: boolean
  locale: string
  namespace: string
  source: SkillSource
  filters?: SkillFilters
  onDismiss: () => void
}

export function TaskDiscovery({ method = 'direct', task, run, viewer, signedIn, locale, namespace, source, filters, onDismiss }: Props) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const [progress, setProgress] = useState<DiscoveryProgress>()
  const queryKey = ['skills', 'task-discovery', viewer, locale, source, namespace, filters, method, task, run]
  const discovery = useInfiniteQuery({
    queryKey,
    queryFn: ({ pageParam, signal }) => discoverSkills({
      task, ...(filters && { filters }), ...(method === 'direct' ? {} : { mode: method }), source, namespace: namespace || undefined, locale,
      limit: method === 'direct' ? 8 : 20, topK: 100, ...(pageParam && { cursor: pageParam }),
    }, signal, method === 'auto' && !pageParam ? event => {
      if (!signal.aborted) setProgress(event)
    } : undefined),
    initialPageParam: '',
    getNextPageParam: page => page.nextCursor,
    enabled: signedIn,
    retry: false,
    gcTime: 0,
    staleTime: Infinity,
    meta: { skipGlobalErrorHandler: true },
  })
  const returnTo = toRouterPath(window.location.pathname, window.location.search)
  const status = discovery.error instanceof ApiError ? discovery.error.status : undefined
  const needsLogin = !signedIn || status === 401
  const invalidCursor = discovery.isFetchNextPageError && status === 400
  const denied = status === 403
  const items = needsLogin || denied ? [] : discovery.data?.pages.flatMap(page => page.items) ?? []
  const showMore = !needsLogin && !invalidCursor && !denied && discovery.hasNextPage
  const showProgress = discovery.isFetching && !discovery.isFetchingNextPage && method === 'auto'
  const restart = () => {
    setProgress(undefined)
    void queryClient.resetQueries({ queryKey, exact: true })
  }

  const steps = needsLogin || denied ? [] : discovery.data?.pages[0]?.steps ?? []
  const recommendation = discovery.data?.pages.at(-1)?.recommendation

  return <section className="min-w-0 rounded-lg border border-border bg-card px-4 py-4 sm:px-5" aria-labelledby="market-discovery-heading">
    <div className="flex items-start justify-between gap-3">
      <div className="min-w-0">
        <h2 id="market-discovery-heading" className="text-lg font-semibold">{t('search.discovery.matches')}</h2>
        <p className="mt-0.5 line-clamp-2 break-words text-sm text-muted-foreground">{task}</p>
      </div>
      <Button type="button" size="icon" variant="ghost" className="shrink-0" onClick={onDismiss} aria-label={t('search.discovery.dismiss')}>
        <X aria-hidden="true" className="size-4" />
      </Button>
    </div>
    {!needsLogin && showProgress && <TaskProgress progress={progress} />}
    {needsLogin ? <Link className="mt-3 inline-flex items-center gap-1.5 text-sm font-medium text-primary underline underline-offset-4" to="/login" search={{ returnTo }}>
      {t('search.discovery.login')}<ArrowUpRight aria-hidden="true" className="size-4" />
    </Link> : <div className="mt-3" aria-busy={discovery.isFetching}>
      {discovery.isError && <p role="alert" className="text-sm text-muted-foreground">{t(denied ? 'search.discovery.denied'
        : invalidCursor ? 'search.discovery.restart' : discovery.isFetchNextPageError ? 'search.market.appendFailed' : 'search.discovery.failed')}</p>}
      {discovery.isFetching && !showProgress && <p role="status" className="text-sm text-muted-foreground">{t(discovery.isFetchingNextPage ? 'search.market.loadingMore' : 'search.discovery.loading')}</p>}
      {discovery.isSuccess && !discovery.isFetching && steps.length === 0 && items.length === 0 &&
        <p role="status" className="text-sm text-muted-foreground">{t(showMore ? 'search.discovery.emptyPage' : 'search.noResults')}</p>}
      {steps.length > 0
        ? <TaskRecommendations steps={steps} items={items} recommendation={recommendation} showMore={showMore} returnTo={returnTo} />
        : items.length > 0 && <ul className="divide-y divide-border border-t border-border">{items.map(item => (
          <li key={coordinate(item)} className="min-w-0 py-3">
            <SkillDetails item={item} returnTo={returnTo} fitReason={item.fitReason} />
          </li>
        ))}</ul>}
      {showMore && <Button type="button" variant="outline" size="sm" className="mt-2" disabled={discovery.isFetching} onClick={() => void discovery.fetchNextPage({ cancelRefetch: false })}>
        {t(discovery.isFetchNextPageError ? 'search.source.retry' : 'search.market.loadMore')}
      </Button>}
      {discovery.isError && !denied && !showMore && <Button type="button" variant="outline" size="sm" className="mt-2" onClick={restart}>
        {t('search.source.retry')}
      </Button>}
    </div>}
  </section>
}
