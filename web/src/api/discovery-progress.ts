import type { components } from './generated/schema'
import { ApiError } from '@/shared/lib/api-error'

export const discoveryStages = ['PLANNING', 'RETRIEVING', 'SELECTING', 'ASSEMBLING'] as const
export type DiscoveryProgress = { stage: typeof discoveryStages[number], steps: string[] }
type Result = components['schemas']['SkillDiscoveryResponse']

// A UTF-8 character or a line may span multiple network chunks. Only the final
// envelope can complete the query. Losing a stream is never an empty success.
export async function readDiscoveryProgress(response: Response, onProgress: (value: DiscoveryProgress) => void): Promise<Result> {
  if (!response.body) throw new ApiError('Missing search response', 502)
  // Chromium can report ERR_ABORTED even after the last NDJSON chunk when
  // directly locking the fetch body. Use the native response tee, dropping
  // the unused branch immediately so it never buffers a second result.
  const stream = response.clone()
  void response.body.cancel().catch(() => undefined)
  const reader = stream.body!.getReader()
  const decoder = new TextDecoder('utf-8', { fatal: true })
  let buffer = ''
  let result: Result | undefined
  try {
    let done = false
    while (!done) {
      const chunk = await reader.read()
      done = chunk.done
      buffer += decoder.decode(chunk.value, { stream: !done })
      const lines = buffer.split('\n')
      buffer = done ? '' : lines.pop() ?? ''
      for (const line of lines) {
        if (!line.trim()) continue
        if (result) throw new ApiError('Unexpected data after search results', 502)
        const event = JSON.parse(line)
        if (discoveryStages.includes(event?.stage) && Array.isArray(event.steps)
          && event.steps.length <= 8 && event.steps.every((step: unknown) => typeof step === 'string')) {
          onProgress({ stage: event.stage, steps: event.steps })
        } else if (event?.code === 0 && Array.isArray(event.data?.items)) {
          result = event.data
        } else if (Number.isInteger(event?.code) && event.code >= 400 && event.code < 600) {
          throw new ApiError(event.msg, event.code)
        } else {
          throw new ApiError('Invalid search response', 502)
        }
      }
    }
    if (!result) throw new ApiError('Incomplete search response', 502)
    return result
  } catch (error) {
    await reader.cancel().catch(() => undefined)
    throw error
  } finally {
    reader.releaseLock()
  }
}
