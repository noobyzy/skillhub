import { describe, expect, it, vi } from 'vitest'
import { readDiscoveryProgress } from './discovery-progress'

vi.mock('@/i18n/config', () => ({ default: { exists: () => false } }))

describe('task discovery progress', () => {
  it('delivers events before completion and preserves UTF-8 split across network chunks', async () => {
    let stream!: ReadableStreamDefaultController<Uint8Array>
    const body = new ReadableStream<Uint8Array>({ start(controller) { stream = controller } })
    const progress = vi.fn()
    const result = readDiscoveryProgress(new Response(body), progress)
    const encoder = new TextEncoder()
    const stages = encoder.encode('{"stage":"PLANNING","steps":[]}\n{"stage":"RETRIEVING","steps":["访谈"]}\r\n')
    stream.enqueue(stages.slice(0, -6))
    await vi.waitFor(() => expect(progress).toHaveBeenCalledTimes(1))
    stream.enqueue(stages.slice(-6))
    await vi.waitFor(() => expect(progress).toHaveBeenLastCalledWith({ stage: 'RETRIEVING', steps: ['访谈'] }))
    stream.enqueue(encoder.encode('{"stage":"SELECTING","steps":["访谈"]}\n{"code":0,"data":{"items":[]}}'))
    stream.close()
    await expect(result).resolves.toEqual({ items: [] })
    expect(progress).toHaveBeenCalledTimes(3)
  })

  it('lets the server close a successful response without cancelling it', async () => {
    const cancel = vi.fn()
    let stream!: ReadableStreamDefaultController<Uint8Array>
    const body = new ReadableStream<Uint8Array>({ start(controller) { stream = controller }, cancel })
    const result = readDiscoveryProgress(new Response(body), vi.fn())
    stream.enqueue(new TextEncoder().encode('{"code":0,"data":{"items":[]}}\n'))
    await Promise.resolve()
    stream.close()
    await expect(result).resolves.toEqual({ items: [] })
    expect(cancel).not.toHaveBeenCalled()
  })

  it.each([
    ['{"stage":"PLANNING","steps":[]}\n', 502],
    ['{"stage":"SELECTING","steps":[1]}\n', 502],
    ['{"stage":"PLANNING","steps":[]}\n{"code":503,"msg":"Unavailable","data":null}\n', 503],
    ['{"code":403,"msg":"Denied","data":null}\n', 403],
  ])('rejects truncated, invalid and failed streams (%s)', async (line, status) => {
    await expect(readDiscoveryProgress(new Response(line), vi.fn())).rejects.toMatchObject({ status })
  })
})
