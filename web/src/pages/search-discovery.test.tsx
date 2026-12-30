// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { afterEach, expect, it, vi } from 'vitest'
import { TaskDiscovery } from '@/features/search/task-discovery'
import { discoverSkills } from '@/api/client'
import { ApiError } from '@/shared/lib/api-error'

vi.mock('@/api/client', () => ({ discoverSkills: vi.fn() }))
vi.mock('@tanstack/react-router', () => ({ Link: ({ children }: { children: ReactNode }) => <a href="#skill">{children}</a> }))
vi.mock('react-i18next', async importOriginal => ({
  ...await importOriginal<Record<string, unknown>>(),
  useTranslation: () => ({ t: (key: string) => key }),
}))
afterEach(() => { cleanup(); vi.resetAllMocks() })

const task = '把开会时说好的事列成待办'
const note = { namespace: 'team', slug: 'notes', latestVersion: '1.0.2', displayName: 'Notes', summary: 'Meeting notes', source: 'platform', rank: 1, matchType: 'semantic', fitReason: 'Extracts notes',
  labels: [], metadata: { name: 'notes', description: 'Meeting notes' },
  evaluation: { ootb: null, os: null, supportedOs: [], capabilities: [], domain: null, orientation: null,
    quality: { safety: null, completeness: null, actionability: null, maintainability: null, cost_awareness: null } },
  download: { type: 'api', url: null, obsUri: null },
} satisfies import('@/api/generated/schema').components['schemas']['SkillDiscoveryItem']

function renderResults(signedIn = true) {
  const onDismiss = vi.fn()
  render(<QueryClientProvider client={new QueryClient()}>
    <TaskDiscovery task={task} run={1} viewer={signedIn ? 'reader' : null} signedIn={signedIn} source="github" namespace="team" locale="zh" onDismiss={onDismiss} />
  </QueryClientProvider>)
  return onDismiss
}

it('prompts guests to sign in without making a task request', () => {
  const dismiss = renderResults(false)
  expect(screen.getByRole('link', { name: 'search.discovery.login' })).toBeTruthy()
  expect(discoverSkills).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: 'search.discovery.dismiss' }))
  expect(dismiss).toHaveBeenCalledOnce()
})

it('distinguishes failed retrieval from an empty result on retry', async () => {
  vi.mocked(discoverSkills).mockRejectedValueOnce(new Error('unavailable')).mockResolvedValueOnce({ items: [] })
  renderResults()
  await screen.findByRole('alert')
  expect(vi.mocked(discoverSkills).mock.calls[0]?.[0]).toEqual({ task, source: 'github', namespace: 'team', locale: 'zh', limit: 8, topK: 100 })
  fireEvent.click(screen.getByRole('button', { name: 'search.source.retry' }))
  await waitFor(() => expect(screen.getByRole('status').textContent).toBe('search.noResults'))
  expect(screen.queryByRole('alert')).toBeNull()
})

it('continues an empty batch with the submitted task and appends results in order', async () => {
  vi.mocked(discoverSkills).mockResolvedValueOnce({ items: [], nextCursor: 'first' })
    .mockResolvedValueOnce({ items: [note], nextCursor: 'second' })
    .mockResolvedValueOnce({ items: [{ ...note, slug: 'actions', displayName: 'Actions' }] })
  renderResults()
  await screen.findByText('search.discovery.emptyPage')
  fireEvent.click(screen.getByRole('button', { name: 'search.market.loadMore' }))
  await screen.findByText('team/notes@1.0.2')
  expect(vi.mocked(discoverSkills).mock.calls[1]?.[0]).toMatchObject({ task, cursor: 'first' })
  fireEvent.click(screen.getByRole('button', { name: 'search.market.loadMore' }))
  await screen.findByText('team/actions@1.0.2')
  expect(screen.getAllByRole('link').map(link => link.textContent)).toEqual(['Notes', 'Actions'])
  expect(screen.queryByRole('button', { name: 'search.market.loadMore' })).toBeNull()
})

it('preserves the old page until the reader restarts after an invalid cursor', async () => {
  vi.mocked(discoverSkills).mockResolvedValueOnce({ items: [note], nextCursor: 'old' })
    .mockRejectedValueOnce(new ApiError('Search changed', 400))
    .mockResolvedValueOnce({ items: [] })
  renderResults()
  await screen.findByText('team/notes@1.0.2')
  fireEvent.click(screen.getByRole('button', { name: 'search.market.loadMore' }))
  expect((await screen.findByRole('alert')).textContent).toBe('search.discovery.restart')
  expect(screen.getByText('team/notes@1.0.2')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'search.market.loadMore' })).toBeNull()
  fireEvent.click(screen.getByRole('button', { name: 'search.source.retry' }))
  await screen.findByText('search.noResults')
  expect(screen.queryByText('team/notes@1.0.2')).toBeNull()
  expect(vi.mocked(discoverSkills).mock.calls[2]?.[0]).not.toHaveProperty('cursor')
})

it.each([401, 403])('hides previously loaded results after an access error %i', async (status) => {
  vi.mocked(discoverSkills).mockResolvedValueOnce({ items: [note], nextCursor: 'more' })
    .mockRejectedValueOnce(new ApiError('Access denied', status))
  renderResults()
  await screen.findByText('team/notes@1.0.2')
  fireEvent.click(screen.getByRole('button', { name: 'search.market.loadMore' }))
  await screen.findByText(status === 401 ? 'search.discovery.login' : 'search.discovery.denied')
  expect(screen.queryByText('team/notes@1.0.2')).toBeNull()
})

it('renders a 200-character evidence quote in full with the localized reason', async () => {
  const quote = '📄' + '文'.repeat(199)
  const fitReason = `技能文档摘录「${quote}」`
  vi.mocked(discoverSkills).mockResolvedValueOnce({ items: [{ ...note, fitReason }] })
  renderResults()
  expect((await screen.findByText(fitReason)).textContent).toBe(fitReason)
})

it.each(['manual', 'auto'] as const)('groups %s matches while preserving uncovered steps and the mode on pagination', async method => {
  const steps = ['转写录音', '整理表格', '制作幻灯片']
  const shared = { ...note, stepIds: [1, 2], stepMatches: [
    { stepId: 1, score: 92, specialist: false, fitReason: 'Transcribes recordings' },
    { stepId: 2, score: 96, specialist: true, fitReason: 'Creates tables' },
  ] }
  vi.mocked(discoverSkills).mockResolvedValueOnce({
    steps, items: [shared], nextCursor: 'more', recommendation: { primary: [1, 1, 0], minimum: [1, 1, 0] },
  }).mockResolvedValueOnce({
    steps, items: [{ ...note, slug: 'slides', displayName: 'Slides', stepIds: [3] }, {
      ...note, slug: 'audio', displayName: 'Audio', stepIds: [1],
    }], recommendation: { primary: [3, 1, 2], minimum: [1, 1, 2] },
  })
  render(<QueryClientProvider client={new QueryClient()}>
    <TaskDiscovery method={method} task={steps.join('\n')} run={2} viewer="reader" signedIn source="all"
      namespace="" locale="zh" onDismiss={vi.fn()} />
  </QueryClientProvider>)
  await screen.findByText('search.discovery.uncovered')
  expect(screen.getAllByText('team/notes@1.0.2')).toHaveLength(1)
  expect(screen.getAllByText('search.discovery.primary')).toHaveLength(2)
  const quote = screen.getByText('Transcribes recordings')
  expect(quote.hidden).toBe(true)
  fireEvent.click(screen.getByRole('button', { name: 'search.discovery.showEvidence' }))
  expect(quote.hidden).toBe(false)
  fireEvent.click(screen.getByRole('button', { name: 'search.discovery.hideEvidence' }))
  expect(quote.hidden).toBe(true)
  expect(screen.getByText('Creates tables')).toBeTruthy()
  expect(screen.getByText('search.discovery.alsoMatches')).toBeTruthy()
  const card = screen.getByText('team/notes@1.0.2').closest('li')!
  card.scrollIntoView = vi.fn()
  expect(card.parentElement?.previousElementSibling?.textContent).toContain('整理表格')
  for (const button of screen.getAllByRole('button', { name: /search.discovery.reuse|Notes/ })) {
    fireEvent.click(button)
    expect(document.activeElement).toBe(card)
  }
  expect(card.scrollIntoView).toHaveBeenCalledTimes(2)
  expect(discoverSkills).toHaveBeenCalledOnce()
  expect(vi.mocked(discoverSkills).mock.calls[0][0]).toMatchObject({ mode: method, limit: 20, task: steps.join('\n') })
  fireEvent.click(screen.getByRole('button', { name: 'search.market.loadMore' }))
  await screen.findByText('team/slides@1.0.2')
  expect(vi.mocked(discoverSkills).mock.calls[1][0]).toMatchObject({ mode: method, cursor: 'more' })
  expect(screen.queryByText('search.discovery.uncovered')).toBeNull()
  expect(screen.getAllByText('search.discovery.primary')).toHaveLength(3)
  expect(screen.getByText('team/audio@1.0.2').closest('li')?.textContent).toContain('search.discovery.primary')
  expect(screen.getAllByRole('button', { name: /search.discovery.stepNumbers/ })).toHaveLength(2)
  expect(screen.getAllByText('team/notes@1.0.2')).toHaveLength(1)
  expect(discoverSkills).toHaveBeenCalledTimes(2)
})

it('merges only identical versions across pages and retains older step evidence', async () => {
  const steps = ['A', 'B']
  vi.mocked(discoverSkills).mockResolvedValueOnce({
    steps, items: [{ ...note, stepIds: [1] }], nextCursor: 'more',
  }).mockResolvedValueOnce({
    steps, items: [{ ...note, stepIds: [2], fitReason: 'Second step' },
      { ...note, latestVersion: '2.0.0', stepIds: [2], fitReason: 'Newer' }],
    recommendation: { primary: [1, 3], minimum: [1, 2] },
  })
  render(<QueryClientProvider client={new QueryClient()}>
    <TaskDiscovery method="manual" task="A&#10;B" run={2} viewer="reader" signedIn source="all"
      namespace="" locale="zh" onDismiss={vi.fn()} />
  </QueryClientProvider>)
  fireEvent.click(await screen.findByRole('button', { name: 'search.market.loadMore' }))
  await screen.findByText('team/notes@2.0.0')
  expect(screen.getAllByText('team/notes@1.0.2')).toHaveLength(1)
  expect(screen.getByText('Second step')).toBeTruthy()
  expect(screen.getByText(note.fitReason)).toBeTruthy()
  expect(screen.getAllByRole('button', { name: /search.discovery.stepNumbers/ })).toHaveLength(1)
})

it('reports actual auto phases, discards the previous plan on retry and aborts on unmount', async () => {
  const mock = vi.mocked(discoverSkills)
  let reject!: (reason: unknown) => void
  mock.mockImplementationOnce(() => new Promise((_, fail) => { reject = fail }))
    .mockImplementationOnce(() => new Promise(() => undefined))
  const view = render(<QueryClientProvider client={new QueryClient()}>
    <TaskDiscovery method="auto" task={task} run={3} viewer="reader" signedIn source="all"
      namespace="" locale="zh" onDismiss={vi.fn()} />
  </QueryClientProvider>)
  await waitFor(() => expect(mock).toHaveBeenCalledOnce())
  const report = mock.mock.calls[0][2]!
  expect(screen.getByRole('status').textContent).toBe('search.discovery.loading')
  act(() => report({ stage: 'PLANNING', steps: [] }))
  expect(screen.getByText('search.discovery.planning').getAttribute('aria-current')).toBe('step')
  act(() => report({ stage: 'RETRIEVING', steps: ['转写音频', '按客户整理'] }))
  expect(screen.getByText('转写音频')).toBeTruthy()
  act(() => report({ stage: 'SELECTING', steps: ['转写音频', '按客户整理'] }))
  expect(screen.getByText('search.discovery.selecting').getAttribute('aria-current')).toBe('step')
  expect(mock).toHaveBeenCalledOnce()
  reject(new ApiError('Unavailable', 503))
  await screen.findByRole('alert')
  expect(screen.queryByText('转写音频')).toBeNull()
  fireEvent.click(screen.getByRole('button', { name: 'search.source.retry' }))
  await waitFor(() => expect(mock).toHaveBeenCalledTimes(2))
  expect(screen.getByRole('status').textContent).toBe('search.discovery.loading')
  expect(screen.queryByText('按客户整理')).toBeNull()
  const signal = mock.mock.calls[1][1]!
  view.unmount()
  expect(signal.aborted).toBe(true)
})

it('keeps the same hard filters after an empty task page', async () => {
  const filters = { labels: ['code'], capabilities: ['数据分析'], quality: { safety: { min: 'Good' as const } } }
  vi.mocked(discoverSkills).mockResolvedValueOnce({ items: [], nextCursor: 'next' }).mockResolvedValueOnce({ items: [note] })
  render(<QueryClientProvider client={new QueryClient()}>
    <TaskDiscovery task={task} run={1} viewer="reader" signedIn source="all" namespace="" locale="zh"
      filters={filters} onDismiss={() => {}} />
  </QueryClientProvider>)
  fireEvent.click(await screen.findByRole('button', { name: 'search.market.loadMore' }))
  await screen.findByText('team/notes@1.0.2')
  expect(vi.mocked(discoverSkills).mock.calls.map(([body]) => [body.filters, body.cursor])).toEqual([
    [filters, undefined], [filters, 'next'],
  ])
})
