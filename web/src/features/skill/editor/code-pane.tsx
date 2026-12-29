import { useEffect, useRef, useState } from 'react'
import { basicSetup, EditorView } from 'codemirror'
import { markdown } from '@codemirror/lang-markdown'
import { python } from '@codemirror/lang-python'
import { javascript } from '@codemirror/lang-javascript'
import { json } from '@codemirror/lang-json'
import { yaml } from '@codemirror/lang-yaml'

function language(path: string) {
  if (/\.md$/i.test(path)) return markdown()
  if (/\.py$/i.test(path)) return python()
  if (/\.[cm]?[jt]sx?$/i.test(path)) return javascript({ jsx: path.endsWith('x'), typescript: /\.tsx?$/.test(path) })
  if (/\.json$/i.test(path)) return json()
  if (/\.ya?ml$/i.test(path)) return yaml()
  return []
}

const editorTheme = EditorView.theme({
  '&': { height: '100%', fontSize: '14px', minWidth: 0, background: 'hsl(var(--background))' },
  '.cm-scroller': { fontFamily: 'ui-monospace, SFMono-Regular, Consolas, monospace', lineHeight: '1.65', overflow: 'auto' },
  '.cm-content': { padding: '14px 0', caretColor: 'hsl(var(--foreground))' },
  '.cm-line': { padding: '0 14px' },
  '.cm-cursor': { borderLeftColor: 'hsl(var(--foreground))' },
  '.cm-gutters, .cm-panels': { background: 'hsl(var(--muted))', color: 'hsl(var(--muted-foreground))', borderColor: 'hsl(var(--border))' },
  '.cm-activeLineGutter, .cm-activeLine': { background: 'hsl(var(--primary) / 0.07)' },
  '&.cm-focused': { outline: 'none' },
})

/** A keyed pane owns one editor session. Parent draft state survives file switches. */
export default function CodePane({ path, value, onChange }: {
  path: string; value: string; onChange: (value: string) => void
}) {
  const parent = useRef<HTMLDivElement>(null)
  const listener = useRef(onChange)
  const [initial] = useState(value)
  useEffect(() => { listener.current = onChange }, [onChange])
  useEffect(() => {
    if (!parent.current) return
    const editor = new EditorView({
      parent: parent.current,
      doc: initial,
      extensions: [basicSetup, language(path), EditorView.lineWrapping, editorTheme,
        EditorView.contentAttributes.of({ 'aria-label': path, spellcheck: 'false', translate: 'no' }),
        EditorView.updateListener.of(event => {
          if (event.docChanged) listener.current(event.state.doc.toString())
        }),
      ],
    })
    return () => editor.destroy()
  }, [path, initial])
  return <div ref={parent} className="h-full min-h-0 min-w-0 overflow-hidden" />
}
