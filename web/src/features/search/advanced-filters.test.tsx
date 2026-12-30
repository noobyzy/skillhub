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
    labels: ['code'], capabilities: ['数据分析'], ootb: 'yes', os: ['nonUniversal'],
    domain: ['均衡'], orientation: ['均衡'], quality: { safety: { in: ['Poor', 'Good'] }, actionability: { min: 'Average' } },
  })
})

it('retains old category URLs and does not serialize empty constraints', () => {
  const old = combineFilters('code', { labels: ['code'] })
  expect(filterParams(old)).toEqual({ label: 'code' })
  expect(filterParams({ labels: [], domain: [], os: undefined })).toEqual({ label: '' })
  expect(filterParams(withGrade(old, 'safety', { in: [] }))).toEqual({ label: 'code' })
  const params = filterParams({ ...old, capabilities: ['数据分析', 'PPT', 'PPT'], os: ['universal'] })
  expect(readFilterParams(JSON.parse(JSON.stringify(params.filters)))).toEqual({
    labels: ['code'], capabilities: ['PPT', '数据分析'], os: ['universal'],
  })
  expect(() => readFilterParams({ capabilities: 'PPT' })).toThrow()
  expect(() => readFilterParams({ quality: { safety: { in: [], min: 'Poor' } } })).toThrow()
})

it('requires every supported system and clears children on branch changes and reset', () => {
  const onChange = vi.fn()
  render(<QueryClientProvider client={new QueryClient()}>
    <AdvancedFilters labels={[]} value={{}} onChange={onChange} />
  </QueryClientProvider>)
  const click = (key: string) => fireEvent.click(screen.getByText('search.advanced.' + key))
  click('title')
  click('profile')
  expect(screen.queryByText('search.advanced.systemNames.win')).toBeNull()
  click('nonUniversal')
  const boxes = screen.getAllByRole('checkbox', { name: /systemNames/ })
  expect(boxes).toHaveLength(6)
  boxes.forEach(input => fireEvent.click(input))
  expect(screen.getByRole('alert').textContent).toContain('systemConflict')
  const apply = screen.getByText(/search.market.apply/)
  expect(apply.hasAttribute('disabled')).toBe(true)
  fireEvent.click(apply)
  expect(onChange).not.toHaveBeenCalled()
  click('useUniversal')
  expect(screen.queryByText('search.advanced.systemNames.win')).toBeNull()
  expect(apply.hasAttribute('disabled')).toBe(false)
  click('nonUniversal')
  expect(screen.queryAllByRole('checkbox', { name: /systemNames/, checked: true })).toHaveLength(0)
  click('systemNames.win')
  click('universal')
  expect(screen.getByRole('checkbox', { name: /systemNames.win/ }).getAttribute('type')).toBe('checkbox')
  click('universal')
  expect(screen.getByText('search.advanced.unionRule')).toBeTruthy()
  expect(screen.getAllByRole('checkbox', { checked: true })).toHaveLength(3)
  click('nonUniversal')
  expect(screen.queryByText('search.advanced.systemNames.win')).toBeNull()
  expect(screen.getAllByRole('checkbox', { checked: true })).toHaveLength(1)
  click('allSystems')
  expect(screen.queryByText('search.advanced.systemNames.win')).toBeNull()
  click('nonUniversal')
  click('systemNames.linux')
  click('clear')
  expect(screen.queryByText('search.advanced.systemNames.win')).toBeNull()
  click('nonUniversal')
  click('systemNames.linux')
  click('systemNames.win')
  fireEvent.click(apply)
  expect(onChange).toHaveBeenCalledWith({ os: ['nonUniversal'], supportedOs: ['win', 'linux'] })
})

it('normalizes shared URLs, rejects conflicts and omits empty or stale selections', () => {
  const input = { os: 'nonUniversal', supportedOs: ['linux', 'win', 'win'] } as const
  const expected = { os: ['nonUniversal'], supportedOs: ['win', 'linux'] }
  expect(readFilterParams(input)).toEqual(expected)
  expect(filterParams({ os: [input.os], supportedOs: [...input.supportedOs] }).filters).toEqual(expected)
  expect(filterParams({ os: ['nonUniversal'], supportedOs: [] }).filters).toEqual({ os: ['nonUniversal'] })
  expect(filterParams({ os: ['universal'], supportedOs: ['win'] }).filters).toEqual({ os: ['universal'] })
  for (const value of [undefined, 'universal']) {
    expect(() => readFilterParams({ os: value, supportedOs: ['win'] })).toThrow()
  }
  for (const value of [null, 'win', [], ['windows'], ['win', 'linux', 'macos', 'Android', 'ios', 'HarmonyOS']]) {
    expect(() => readFilterParams({ os: ['nonUniversal'], supportedOs: value })).toThrow()
  }
})


it('keeps both ranges distinct from omission and normalizes the route and request in the same order', () => {
  const both = ['universal', 'nonUniversal']
  const clean = readFilterParams({ os: ['nonUniversal', 'universal', 'nonUniversal'], supportedOs: ['win', 'win'] })
  expect(clean).toEqual({ os: both, supportedOs: ['win'] })
  expect(filterParams(clean!).filters).toEqual(clean)
  expect(filterParams({ os: ['nonUniversal', 'universal'] }).filters).toEqual({ os: both })
  expect(readFilterParams({ os: 'universal' })).toEqual({ os: ['universal'] })
  for (const os of [null, [], ['bad'], [1], ['universal', false]]) {
    expect(() => readFilterParams({ os })).toThrow()
  }
})
