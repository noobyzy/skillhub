// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { renderApiGuide } from '@/docs/render-api-guide'
import { chapters, exampleFor, guide, modes } from './discovery-guide'
import { LandingApiGuide } from './landing-api-guide'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}))
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
vi.mock('@/features/skill/markdown-renderer', () => ({
  MarkdownRenderer: ({ content }: { content: string }) => <div>{content}</div>,
}))

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('published discovery guide', () => {
  it('renders examples against the configured HTTPS endpoint only', () => {
    const url = 'https://registry.example/api/v1/skills/discover'
    expect(renderApiGuide(url, 'https://hub.example:8082/hub/')).toBe('https://hub.example:8082/hub/api/v1/skills/discover')
    expect(renderApiGuide(url)).toBe(url)
    for (const invalid of ['http://hub.example', 'https://user@hub.example', 'https://hub.example/?query=1']) {
      expect(() => renderApiGuide(url, invalid)).toThrow()
    }
  })

  it.each(modes)('has a paired request and anonymized real response for %s', mode => {
    const { python, json } = exampleFor(mode)
    expect(python).toContain(`"mode": "${mode}"`)
    expect(python).toContain('os.environ["SKILLHUB_API_TOKEN"]')
    expect(python).not.toContain('verify=False')
    const result = JSON.parse(json)
    expect(result.code).toBe(0)
    expect(result.data.items.length).toBeGreaterThan(0)
    for (const item of result.data.items) {
      expect(item.evaluation.supportedOs).toEqual(expect.any(Array))
      if (mode === 'manual') expect(item.evaluation.supportedOs).toEqual(expect.arrayContaining(['win', 'linux']))
      expect(item.namespace).toBe('example')
      expect(item.download.obsUri).toMatch(/^obs:\/\/example-bucket\//)
    }
    if (mode !== 'direct') {
      expect(result.data.recommendation.primary.length).toEqual(result.data.steps.length)
    }
  })

  it('uses the same code, JSON and complete Markdown for display and copy', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText } })
    render(<LandingApiGuide />)
    const click = (key: string) => fireEvent.click(screen.getByText('apiGuide.' + key))
    const copy = async (key: string, text: string) => {
      click(key)
      await waitFor(() => expect(writeText).toHaveBeenLastCalledWith(text))
    }
    await copy('copyDoc', guide)
    expect(screen.getByText('apiGuide.download').getAttribute('download')).toBe('task-discovery-api.md')
    for (const mode of modes) {
      click(mode)
      const { python, json } = exampleFor(mode)
      click('python')
      expect(screen.getByRole('tabpanel').textContent).toBe(python)
      await copy('copyCode', python)
      fireEvent.keyDown(screen.getByText('apiGuide.python'), { key: 'ArrowRight' })
      expect(screen.getByRole('tabpanel').textContent).toBe(json)
      await copy('copyJson', json)
    }
  })

  it('makes each chapter available in the reading dialog', async () => {
    render(<LandingApiGuide />)
    fireEvent.click(screen.getByText('apiGuide.read'))
    expect(screen.getByRole('combobox').children.length).toBe(chapters.length)
    fireEvent.change(screen.getByRole('combobox'), { target: { value: '6' } })
    await waitFor(() => expect(screen.getByRole('article').textContent).toContain(chapters[6].body))
    expect(chapters[6].body).toContain('cost_awareness')
  })
})
