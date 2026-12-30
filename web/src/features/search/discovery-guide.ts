import template from '@/docs/task-discovery-api.md?raw'
import { renderApiGuide } from '@/docs/render-api-guide'

export const guide = renderApiGuide(template, import.meta.env.VITE_SKILLHUB_PUBLIC_URL)
export const chapters = guide.split(/^## /m).map((content, index) => ({
  title: content.split('\n', 1)[0].replace(/^# /, ''),
  body: content.slice(content.indexOf('\n')).trim(),
  number: index,
}))

export const modes = ['direct', 'auto', 'manual'] as const
export type ExampleMode = typeof modes[number]

// Only the paired Python/JSON blocks in the guide are presented as runnable examples.
export function exampleFor(mode: ExampleMode) {
  const chapter = chapters.find(c => c.title.endsWith(' · ' + mode))
  const python = chapter?.body.match(/```python\n([\s\S]*?)\n```/)?.[1]
  const json = chapter?.body.match(/```json\n([\s\S]*?)\n```/)?.[1]
  if (!python || !json) throw new Error('Incomplete discovery example')
  return { python, json }
}
