// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { AdvancedFilters } from './advanced-filters'
import { combineFilters, filterParams, readFilterParams, withGrade } from './skill-filters'

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
vi.mock('@/api/client', () => ({ fetchJson: async () => ({ '数据分析': 'knowledge-work', PPT: 'knowledge-work' }) }))
afterEach(cleanup)

it('keeps specialties independent of categories and submits only applied constraints', async () => {
  const onChange = vi.fn()
  const labels = [{ slug: 'code', displayName: 'Code', type: 'RECOMMENDED' },
    { slug: 'knowledge-work', displayName: 'Knowledge', type: 'RECOMMENDED' }]
  render(<QueryClientProvider client={new QueryClient()}>
    <AdvancedFilters labels={labels} value={{}} onChange={onChange} />
  </QueryClientProvider>)
  fireEvent.click(screen.getByText('search.advanced.title'))
  fireEvent.click(await screen.findByText('数据分析'))
  fireEvent.click(screen.getByText('Code'))
  expect(screen.getByText('Knowledge').getAttribute('aria-pressed')).toBe('false')
  fireEvent.click(screen.getByText('search.advanced.profile'))
  fireEvent.click(screen.getByText('evaluation.no'))
  fireEvent.click(screen.getByText('evaluation.yes'))
  fireEvent.click(screen.getByText('search.advanced.nonUniversal'))
  fireEvent.click(screen.getByText('evaluation.horizontal.2'))
  fireEvent.click(screen.getByText('evaluation.vertical.2'))
  fireEvent.click(screen.getByText('search.advanced.quality'))
  const safety = within(screen.getByRole('group', { name: 'evaluation.safety' }))
  fireEvent.click(safety.getByText('search.advanced.in'))
  fireEvent.click(safety.getByText('Poor'))
  fireEvent.click(safety.getByText('Good'))
  fireEvent.click(within(screen.getByRole('group', { name: 'evaluation.actionability' })).getByText('Average'))
  expect(onChange).not.toHaveBeenCalled()
  fireEvent.click(screen.getByText(/search.market.apply/))
  expect(onChange).toHaveBeenCalledWith({
    labels: ['code'], capabilities: ['数据分析'], ootb: 'yes', os: 'nonUniversal',
    domain: ['均衡'], orientation: ['均衡'], quality: { safety: { in: ['Poor', 'Good'] }, actionability: { min: 'Average' } },
  })
})

it('retains old category URLs and does not serialize empty constraints', () => {
  const old = combineFilters('code', { labels: ['code'] })
  expect(filterParams(old)).toEqual({ label: 'code' })
  expect(filterParams({ labels: [], domain: [], os: undefined })).toEqual({ label: '' })
  expect(filterParams(withGrade(old, 'safety', { in: [] }))).toEqual({ label: 'code' })
  const params = filterParams({ ...old, capabilities: ['数据分析', 'PPT', 'PPT'], os: 'universal' })
  expect(readFilterParams(JSON.parse(JSON.stringify(params.filters)))).toEqual({
    labels: ['code'], capabilities: ['PPT', '数据分析'], os: 'universal',
  })
  expect(() => readFilterParams({ capabilities: 'PPT' })).toThrow()
  expect(() => readFilterParams({ quality: { safety: { in: [], min: 'Poor' } } })).toThrow()
})
