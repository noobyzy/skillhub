import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent } from 'react'
import { useTranslation } from 'react-i18next'
import {
  BookOpen, ChevronDown, ChevronRight, FileCode2, FileImage, FileJson, FileSpreadsheet,
  FileText, Folder, FolderOpen, Plus, TerminalSquare,
} from 'lucide-react'
import { cn } from '@/shared/lib/utils'
import { getFileExtension } from '../file-type-utils'
import { rootDocument } from './editor-model'
import type { Changes, Entry } from './explorer-model'

const rowHeight = 34
const overscan = 7

function FileGlyph({ path }: { path: string }) {
  const ext = getFileExtension(path)
  const props = { size: 16, 'aria-hidden': true } as const
  if (path === rootDocument) return <BookOpen {...props} className="text-blue-600 dark:text-blue-300" />
  if (/^(png|jpg|jpeg|webp|gif|svg|ico|avif)$/.test(ext)) return <FileImage {...props} className="text-violet-600 dark:text-violet-300" />
  if (/^(json|jsonl|ya?ml|toml|ini|env|cfg)$/.test(ext)) return <FileJson {...props} className="text-amber-700 dark:text-amber-300" />
  if (/^(sh|ps1|zsh|bash|bat)$/.test(ext)) return <TerminalSquare {...props} className="text-emerald-700 dark:text-emerald-300" />
  if (/^(py|[cm]?[jt]sx?|rs|go|java|rb|html|css|sql)$/.test(ext)) return <FileCode2 {...props} className="text-teal-700 dark:text-teal-300" />
  if (/^(csv|xlsx?|tsv)$/.test(ext)) return <FileSpreadsheet {...props} className="text-emerald-700 dark:text-emerald-300" />
  return <FileText {...props} className="text-muted-foreground" />
}

function Filename({ name, query }: { name: string; query: string }) {
  const term = query.trim().split('/').pop() ?? ''
  const start = name.toLowerCase().indexOf(term.toLowerCase())
  if (!term || start < 0) return name
  return <>{name.slice(0, start)}<mark className="rounded-sm bg-amber-200/80 text-inherit dark:bg-amber-400/30">
    {name.slice(start, start + term.length)}
  </mark>{name.slice(start + term.length)}</>
}

interface TreeProps {
  rows: Entry[]
  expanded: ReadonlySet<string>
  active: string
  changes: Changes
  query: string
  disabled: boolean
  target: { path: string }
  onToggle: (path: string) => void
  onOpen: (path: string) => void
  onNew: (folder: string) => void
}

/** Fixed-height rows allow even a fully expanded archive to mount only a screenful of files. */
export function ExplorerTree({ rows, expanded, active, changes, query, disabled, target, onToggle, onOpen, onNew }: TreeProps) {
  const { t } = useTranslation()
  const id = useId()
  const viewport = useRef<HTMLDivElement>(null)
  const [height, setHeight] = useState(500)
  const [scroll, setScroll] = useState(0)
  const [cursor, setCursor] = useState(active)
  const index = Math.max(0, rows.findIndex(row => row.path === cursor))
  const from = Math.max(0, Math.min(rows.length - 1, Math.floor(scroll / rowHeight)) - overscan)
  const to = Math.min(rows.length, Math.ceil((scroll + height) / rowHeight) + overscan)

  useLayoutEffect(() => {
    const el = viewport.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(() => {
      if (el.clientHeight) setHeight(el.clientHeight)
    })
    observer.observe(el)
    return () => observer.disconnect()
  }, [])

  function move(position: number) {
    const el = viewport.current
    const next = Math.min(Math.max(position, 0), rows.length - 1)
    if (!el || !rows[next]) return
    setCursor(rows[next].path)
    const top = next * rowHeight
    const bottom = top + rowHeight
    if (el.scrollTop > top) el.scrollTop = top
    else if (bottom > el.scrollTop + el.clientHeight) el.scrollTop = bottom - el.clientHeight
    setScroll(el.scrollTop)
  }

  // A new target explicitly requests a reveal. Editing the document must not reset manual scrolling.
  const lastTarget = useRef<typeof target | null>(null)
  useLayoutEffect(() => {
    if (lastTarget.current === target) return
    lastTarget.current = target
    move(rows.findIndex(row => row.path === target.path))
  })

  function activate(row: Entry) {
    if (disabled) return
    setCursor(row.path)
    if (row.type === 'directory') onToggle(row.path)
    else onOpen(row.path)
  }

  function onKey(event: KeyboardEvent<HTMLDivElement>) {
    const row = rows[index]
    if (!row || disabled || event.altKey || event.metaKey || event.ctrlKey) return
    const folder = row.type === 'directory'
    switch (event.key) {
      case 'Home': move(0); break
      case 'End': move(rows.length - 1); break
      case 'ArrowUp': move(index - 1); break
      case 'ArrowDown': move(index + 1); break
      case 'ArrowRight':
        if (folder && expanded.has(row.path)) move(index + 1)
        else if (folder) onToggle(row.path)
        break
      case 'ArrowLeft':
        if (folder && expanded.has(row.path)) onToggle(row.path)
        else if (row.depth) move(rows.findIndex(item => item.path === row.path.slice(0, row.path.lastIndexOf('/'))))
        break
      case 'Enter': case ' ': activate(row); break
      case 'Insert': onNew(folder ? row.path : row.path.split('/').slice(0, -1).join('/')); break
      default: return
    }
    event.preventDefault()
  }

  return <div ref={viewport} className="group/tree min-h-0 flex-1 overflow-y-auto overscroll-contain px-2 focus-visible:outline-none"
    role="tree" aria-label={t('editor.explorer')} tabIndex={0} aria-disabled={disabled}
    aria-activedescendant={index >= from && index < to ? `${id}-${index}` : undefined}
    onKeyDown={onKey} onScroll={event => setScroll(event.currentTarget.scrollTop)}>
    <div role="none" className="relative" style={{ height: rows.length * rowHeight }}>
      {rows.slice(from, to).map((node, offset) => {
        const i = from + offset
        const folder = node.type === 'directory'
        const open = expanded.has(node.path)
        const selected = node.path === active
        const mark = changes.get(node.path)
        const Chevron = open ? ChevronDown : ChevronRight
        const FolderIcon = open ? FolderOpen : Folder
        const indent = Math.min(node.depth, 7)
        const label = folder ? t('editor.folderCount', { name: node.name, count: node.count }) : node.name
        return <div key={node.path} id={`${id}-${i}`} role="treeitem" title={node.path}
          aria-label={mark ? `${label} · ${t(`editor.${mark}`)}` : label}
          aria-level={node.depth + 1} aria-setsize={node.siblings} aria-posinset={node.position}
          aria-expanded={folder ? open : undefined} aria-selected={folder ? undefined : selected}
          onClick={() => { viewport.current?.focus({ preventScroll: true }); activate(node) }}
          className={cn('group/row absolute inset-x-0 flex cursor-pointer select-none items-center gap-2 rounded-md pr-2 text-[13px] leading-5',
            selected ? 'bg-blue-100/80 font-medium text-blue-950 dark:bg-blue-400/15 dark:text-blue-100' : 'hover:bg-muted',
            folder && 'font-medium', disabled && 'pointer-events-none opacity-50',
            i === index && 'group-focus-visible/tree:outline group-focus-visible/tree:outline-2 group-focus-visible/tree:-outline-offset-2 group-focus-visible/tree:outline-ring')}
          style={{ height: rowHeight - 2, top: i * rowHeight + 1, paddingLeft: 6 + indent * 16 }}>
          {Array.from({ length: indent }, (_, level) => <span key={level} aria-hidden
            className="absolute -inset-y-px w-px bg-border" style={{ left: 13 + level * 16 }} />)}
          {selected && <span aria-hidden className="absolute inset-y-2 left-0 w-[3px] rounded-r bg-blue-600 dark:bg-blue-400" />}
          <span className="flex shrink-0 items-center gap-1">
            {folder ? <>
              <Chevron size={15} aria-hidden className="text-muted-foreground" />
              <FolderIcon aria-hidden size={16} className="fill-amber-400/25 text-amber-700 dark:text-amber-300" />
            </> : <><span className="w-[15px]" /><FileGlyph path={node.path} /></>}
          </span>
          <span className={cn('min-w-0 flex-1 truncate', mark === 'removed' && 'text-destructive line-through')}>
            <Filename name={node.name} query={query} />
          </span>
          {folder && <>
            {node.changed > 0 && <span className="size-1.5 shrink-0 rounded-full bg-blue-500" title={t('editor.count', { count: node.changed })} />}
            <span className="text-xs font-normal tabular-nums text-muted-foreground group-hover/row:hidden">{node.count}</span>
            <button type="button" tabIndex={-1} className="hidden size-6 items-center justify-center rounded hover:bg-background group-hover/row:flex"
              title={t('editor.newIn', { name: node.path })} aria-label={t('editor.newIn', { name: node.path })}
              onClick={event => { event.stopPropagation(); onNew(node.path) }}><Plus size={15} /></button>
          </>}
          {mark && <span className={cn('shrink-0 text-xs font-medium',
            mark === 'added' && 'text-emerald-700 dark:text-emerald-300',
            mark === 'modified' && 'text-blue-700 dark:text-blue-300',
            mark === 'removed' && 'text-destructive')}>{t(`editor.${mark}`)}</span>}
        </div>
      })}
    </div>
  </div>
}
