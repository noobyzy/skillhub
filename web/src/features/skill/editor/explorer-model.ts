import { buildFileTree, type FileTreeNode } from '../file-tree-builder'
import { rootDocument, validPath } from './editor-model'

export type Change = 'added' | 'modified' | 'removed'
export type Changes = ReadonlyMap<string, Change>
type Node = FileTreeNode<{ filePath: string }>
export type Entry = Pick<Node, 'name' | 'path' | 'depth' | 'type'> & {
  count: number
  changed: number
  position: number
  siblings: number
  children: Entry[]
}

export function ancestors(path: string) {
  const parents: string[] = []
  for (let i = path.indexOf('/'); i >= 0; i = path.indexOf('/', i + 1)) parents.push(path.slice(0, i))
  return parents
}

export function canCreate(path: string, paths: readonly string[]) {
  if (!validPath(path)) return false
  const key = path.toLowerCase()
  return !paths.some(p => {
    const other = p.toLowerCase()
    return key === other || key.startsWith(other + '/') || other.startsWith(key + '/')
  })
}

/** Filtering keeps only branches with a matching file. Folder counts describe the filtered tree. */
export function explorerTree(paths: readonly string[], changes: Changes, query: string, changedOnly: boolean) {
  const needle = query.trim().toLowerCase()
  const matches = paths.filter(path => (!changedOnly || changes.has(path)) && path.toLowerCase().includes(needle))
  const tree = buildFileTree(matches.map(filePath => ({ filePath })))
  const main = tree.findIndex(node => node.path === rootDocument)
  if (main > 0) tree.unshift(...tree.splice(main, 1))
  const directories = new Set<string>()
  const initial = new Set<string>()
  function prepare(nodes: Node[]): Entry[] {
    return nodes.map(({ name, path, depth, type, children }, index) => {
      const items = prepare(children ?? [])
      const count = type === 'file' ? 1 : items.reduce((total, item) => total + item.count, 0)
      const changed = type === 'file' ? Number(changes.has(path)) : items.reduce((total, item) => total + item.changed, 0)
      if (type === 'directory') {
        directories.add(path)
        if (paths.length <= 20 && count <= 6) initial.add(path)
      }
      return { name, path, depth, type, count, changed, children: items, position: index + 1, siblings: nodes.length }
    })
  }
  const roots = prepare(tree)
  return { roots, directories, initial, count: matches.length }
}

export function visibleEntries(roots: Entry[], expanded: ReadonlySet<string>) {
  const rows: Entry[] = []
  function visit(entries: Entry[]) {
    for (const node of entries) {
      rows.push(node)
      if (expanded.has(node.path)) visit(node.children)
    }
  }
  visit(roots)
  return rows
}
