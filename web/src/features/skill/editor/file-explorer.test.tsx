/** @vitest-environment jsdom */
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { FileExplorer } from './file-explorer'
import { canCreate, explorerTree, visibleEntries, type Changes } from './explorer-model'

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
afterEach(cleanup)

function mount(changes: Changes = new Map()) {
  const onOpen = vi.fn()
  const onCreate = vi.fn()
  const originals = new Set(['SKILL.md', 'docs/guides/cli.md', 'docs/readme.md', 'src/run.py', 'src/readme.md'])
  render(<FileExplorer active="src/run.py" originals={originals} changes={changes}
    disabled={false} onOpen={onOpen} onCreate={onCreate} />)
  return { onOpen, onCreate }
}

describe('editor file explorer', () => {
  it('keeps the entry point first, preserves directory context and counts draft changes', () => {
    const paths = ['a/b/file.json', 'a/run.py', 'SKILL.md', 'docs/run.py']
    const changes: Changes = new Map([['a/b/file.json', 'removed'], ['a/run.py', 'modified']])
    const tree = explorerTree(paths, changes, '', false)
    expect(tree.roots.map(n => n.path)).toEqual(['SKILL.md', 'a', 'docs'])
    expect(tree.roots[1]).toMatchObject({ count: 2, changed: 2 })
    const result = explorerTree(paths, changes, 'RUN', true)
    expect(visibleEntries(result.roots, result.directories).map(n => n.path)).toEqual(['a', 'a/run.py'])
    expect(result.count).toBe(1)
  })

  it('keeps an unrelated folder collapsed after clearing search and reveals the active file', () => {
    mount()
    fireEvent.click(screen.getByTitle('docs'))
    expect(screen.queryByTitle('docs/guides')).toBeNull()
    const search = screen.getByPlaceholderText('editor.search')
    fireEvent.change(search, { target: { value: 'guides/cli' } })
    expect(screen.getByTitle('docs/guides/cli.md')).toBeTruthy()
    expect(screen.queryByTitle('src/run.py')).toBeNull()
    fireEvent.click(screen.getByLabelText('editor.clearSearch'))
    expect(screen.queryByTitle('docs/guides')).toBeNull()
    fireEvent.click(screen.getByLabelText('editor.collapseAll'))
    expect(screen.queryByTitle('src/run.py')).toBeNull()
    fireEvent.click(screen.getByLabelText('editor.locate'))
    expect(screen.getByTitle('src/run.py').getAttribute('aria-selected')).toBe('true')
  })

  it('lets the keyboard navigate and open files while only showing modified paths', () => {
    const { onOpen } = mount(new Map([['src/run.py', 'modified'], ['docs/new.md', 'added']]))
    fireEvent.click(screen.getByLabelText('editor.changesOnly'))
    expect(screen.queryByTitle('src/readme.md')).toBeNull()
    expect(screen.getByTitle('docs/new.md')).toBeTruthy()
    const tree = screen.getByRole('tree')
    for (const key of ['End', 'ArrowLeft', 'ArrowLeft']) fireEvent.keyDown(tree, { key })
    expect(screen.getByTitle('src').getAttribute('aria-expanded')).toBe('false')
    for (const key of ['ArrowRight', 'ArrowRight', 'Enter']) fireEvent.keyDown(tree, { key })
    expect(onOpen).toHaveBeenCalledWith('src/run.py')
  })

  it('creates under the requested folder and prevents file and directory collisions', () => {
    const { onCreate } = mount()
    fireEvent.click(screen.getByTitle('src').querySelector('button')!)
    const field = screen.getByLabelText('editor.path') as HTMLInputElement
    expect(field.value).toBe('src/')
    fireEvent.change(field, { target: { value: 'src/config.json' } })
    fireEvent.click(screen.getByText('editor.create'))
    expect(onCreate).toHaveBeenCalledWith('src/config.json')
    for (const candidate of ['../x', 'src', 'SRC/RUN.py', 'src/run.py/sub']) {
      expect(canCreate(candidate, ['src/run.py'])).toBe(false)
    }
  })

  it('limits mounted rows even when thousands of matches are expanded', () => {
    const originals = new Set(Array.from({ length: 3500 }, (_, i) => `icons/test-${i}.svg`))
    render(<FileExplorer active="SKILL.md" originals={originals} disabled={false}
      changes={new Map()} onOpen={vi.fn()} onCreate={vi.fn()} />)
    fireEvent.click(screen.getByLabelText('editor.expandAll'))
    expect(screen.getAllByRole('treeitem').length).toBeLessThan(50)
    fireEvent.change(screen.getByPlaceholderText('editor.search'), { target: { value: 'test-3499' } })
    expect(screen.getByTitle('icons/test-3499.svg')).toBeTruthy()
  })
})
