import { memo, useMemo, useState, type KeyboardEvent, type PointerEvent } from 'react'
import { useTranslation } from 'react-i18next'
import {
  ChevronDown, ChevronRight, ChevronsDownUp, ChevronsUpDown, FilePlus2,
  FolderTree, ListFilter, LocateFixed, Search, X,
} from 'lucide-react'
import { Button } from '@/shared/ui/button'
import { Input } from '@/shared/ui/input'
import { cn } from '@/shared/lib/utils'
import { ancestors, canCreate, explorerTree, visibleEntries, type Changes } from './explorer-model'
import { ExplorerTree } from './explorer-tree'

interface Props {
  originals: ReadonlySet<string>
  changes: Changes
  active: string
  disabled: boolean
  onOpen: (path: string) => void
  onCreate: (path: string) => void
}

function sameProps(prev: Props, next: Props) {
  return prev.originals === next.originals && prev.active === next.active && prev.disabled === next.disabled
    && prev.onOpen === next.onOpen && prev.onCreate === next.onCreate
    && prev.changes.size === next.changes.size
    && [...prev.changes].every(([path, status]) => next.changes.get(path) === status)
}

const minWidth = 256
const maxWidth = 460
const clamp = (size: number) => Math.max(minWidth, Math.min(maxWidth, size))
const toolClass = 'size-8 shrink-0 p-0 text-muted-foreground hover:text-foreground'

export const FileExplorer = memo(function FileExplorer({ originals, changes, active, disabled, onOpen, onCreate }: Props) {
  const { t } = useTranslation()
  const [query, setQuery] = useState('')
  const [onlyChanges, setOnlyChanges] = useState(false)
  const [name, setName] = useState<string | null>(null)
  const [invalid, setInvalid] = useState(false)
  const [mobileOpen, setMobileOpen] = useState(false)
  const [width, setWidth] = useState(304)
  const [target, setTarget] = useState({ path: active })
  const paths = useMemo(() => [...new Set([...originals, ...changes.keys()])], [originals, changes])
  const filtering = Boolean(query.trim()) || onlyChanges
  const tree = useMemo(() => explorerTree(paths, changes, query, onlyChanges), [paths, changes, query, onlyChanges])
  const [expanded, setExpanded] = useState(() => tree.initial)
  const [filtered, setFiltered] = useState<Set<string> | null>(null)
  const open = filtering ? (filtered ?? tree.directories) : expanded
  const rows = useMemo(() => visibleEntries(tree.roots, open), [tree.roots, open])
  const expand = filtering ? setFiltered : setExpanded
  const anyOpen = rows.some(row => row.type === 'directory' && open.has(row.path))
  const expandTitle = t(anyOpen ? 'editor.collapseAll' : 'editor.expandAll')

  function toggle(path: string) {
    const next = new Set(open)
    if (next.has(path)) next.delete(path)
    else next.add(path)
    expand(next)
  }

  function reveal(path: string) {
    setQuery('')
    setOnlyChanges(false)
    setFiltered(null)
    setExpanded(prev => new Set([...prev, ...ancestors(path)]))
    setTarget({ path })
  }

  function filter(text: string, changed: boolean) {
    if (!text.trim() && !changed) {
      reveal(active)
      return
    }
    setQuery(text)
    setOnlyChanges(changed)
    setFiltered(null)
    setTarget({ path: '' })
  }

  function newFile(folder: string) {
    setMobileOpen(true)
    setInvalid(false)
    setName(folder ? folder + '/' : '')
  }

  function create() {
    if (name === null || !canCreate(name, paths)) {
      setInvalid(true)
      return
    }
    onCreate(name)
    setName(null)
    reveal(name)
    setMobileOpen(false)
  }

  function resize(event: PointerEvent<HTMLDivElement>) {
    if (!event.currentTarget.hasPointerCapture(event.pointerId)) return
    const parent = event.currentTarget.parentElement
    if (parent) setWidth(clamp(event.clientX - parent.getBoundingClientRect().left))
  }

  function adjust(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === 'ArrowLeft') setWidth(clamp(width - 24))
    else if (event.key === 'ArrowRight') setWidth(clamp(width + 24))
    else if (event.key === 'Home') setWidth(minWidth)
    else if (event.key === 'End') setWidth(maxWidth)
    else return
    event.preventDefault()
  }

  const count = filtering ? `${tree.count}/${paths.length}` : paths.length
  return <>
    <aside className={cn('flex min-h-0 min-w-0 shrink-0 flex-col border-b bg-muted/25 max-md:!w-full md:max-w-[45%] md:border-b-0 md:border-r',
      mobileOpen && 'max-md:h-[48%]')} style={{ width }}>
      <div className="flex shrink-0 items-center gap-1 px-3 py-2">
        <button type="button" onClick={() => setMobileOpen(!mobileOpen)} aria-expanded={mobileOpen}
          className="flex min-w-0 flex-1 items-center gap-2 py-1 text-sm font-semibold md:hidden">
          {mobileOpen ? <ChevronDown size={16}/> : <ChevronRight size={16}/>}
          {t('editor.explorer')} <span className="text-xs font-normal text-muted-foreground">{count}</span>
        </button>
        <h3 className="hidden min-w-0 flex-1 items-center gap-2 text-sm font-semibold md:flex">
          <FolderTree size={16} className="shrink-0 text-muted-foreground" aria-hidden />
          <span className="truncate">{t('editor.explorer')}</span>
          <span className="text-xs font-normal tabular-nums text-muted-foreground">{count}</span>
        </h3>
        <Button variant="ghost" size="xs" className={cn(toolClass, !mobileOpen && 'max-md:hidden')}
          onClick={() => reveal(active)} title={t('editor.locate')} aria-label={t('editor.locate')}><LocateFixed size={16} /></Button>
        <Button variant="ghost" size="xs" className={cn(toolClass, !mobileOpen && 'max-md:hidden')}
          disabled={!tree.directories.size} title={expandTitle} aria-label={expandTitle}
          onClick={() => { expand(anyOpen ? new Set() : tree.directories); setTarget({ path: '' }) }}>
          {anyOpen ? <ChevronsDownUp size={16} /> : <ChevronsUpDown size={16} />}
        </Button>
        <Button size="xs" variant="outline" className="ml-1 gap-1.5 text-xs" disabled={disabled}
          onClick={() => newFile('')}><FilePlus2 size={14} />{t('editor.new')}</Button>
      </div>
      <div className={cn('flex min-h-0 flex-1 flex-col pb-2', !mobileOpen && 'max-md:hidden')}>
        <div className="shrink-0 px-3 pb-2">
          {name !== null ? <form onSubmit={event => { event.preventDefault(); create() }}>
            <div className="flex items-center gap-1">
              <Input autoFocus className="h-8 min-w-0 px-2 text-sm" aria-label={t('editor.path')} aria-invalid={invalid}
                placeholder="config/settings.json" value={name} onChange={event => { setName(event.target.value); setInvalid(false) }} />
              <Button disabled={disabled} size="xs" type="submit">{t('editor.create')}</Button>
              <Button type="button" variant="ghost" size="xs" className={toolClass} aria-label={t('editor.cancelNew')}
                onClick={() => setName(null)}><X size={15} /></Button>
            </div>
            {invalid && <p className="pt-2 text-xs text-destructive" role="alert">{t('editor.invalidPath')}</p>}
          </form> : <div className="flex items-center gap-2">
            <div className="relative min-w-0 flex-1">
              <Search size={14} className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-muted-foreground" />
              <Input className="h-8 pl-8 pr-7 text-sm" placeholder={t('editor.search')} aria-label={t('editor.search')}
                value={query} onChange={event => filter(event.target.value, onlyChanges)} />
              {query && <button type="button" className="absolute inset-y-0 right-0 px-2 text-muted-foreground hover:text-foreground"
                aria-label={t('editor.clearSearch')} onClick={() => filter('', onlyChanges)}><X size={14} /></button>}
            </div>
            <Button variant={onlyChanges ? 'secondary' : 'ghost'} size="xs" className={cn('h-8 gap-1 px-2', onlyChanges && 'bg-blue-100 text-blue-800 dark:bg-blue-400/15 dark:text-blue-200')}
              aria-pressed={onlyChanges} aria-label={t('editor.changesOnly')} title={t('editor.changesOnly')}
              onClick={() => filter(query, !onlyChanges)}>
              <ListFilter size={16} />{changes.size > 0 && <span className="text-xs">{changes.size}</span>}
            </Button>
          </div>}
        </div>
        {rows.length ? <ExplorerTree rows={rows} active={active} target={target} expanded={open} changes={changes}
          query={query} disabled={disabled} onToggle={toggle} onNew={newFile}
          onOpen={path => { onOpen(path); setMobileOpen(false) }} /> :
          <div className="overflow-auto px-4 py-6 text-center">
            <p role="status" className="text-sm text-muted-foreground">{t(onlyChanges && !changes.size ? 'editor.noChanges' : 'editor.empty')}</p>
            <Button size="xs" variant="link" className="mt-1" onClick={() => reveal(active)}>{t('editor.showAll')}</Button>
          </div>}
      </div>
    </aside>
    <div role="separator" aria-orientation="vertical" tabIndex={0} aria-valuenow={width} aria-valuemin={minWidth}
      aria-valuemax={maxWidth} aria-label={t('editor.resize')} title={t('editor.resize')}
      className="relative z-10 -mx-1 hidden w-2 shrink-0 cursor-col-resize touch-none items-center justify-center hover:bg-blue-500/15 focus-visible:outline focus-visible:outline-2 focus-visible:outline-ring md:flex"
      onPointerDown={event => { event.preventDefault(); event.currentTarget.setPointerCapture(event.pointerId) }}
      onPointerMove={resize} onKeyDown={adjust} onDoubleClick={() => setWidth(304)}>
      <span className="h-8 w-[3px] rounded-full bg-border" />
    </div>
  </>
}, sameProps)
