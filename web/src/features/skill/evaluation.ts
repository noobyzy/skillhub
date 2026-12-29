export const systems = ['linux', 'win', 'macos', 'Android', 'ios', 'HarmonyOS'] as const
export const horizontal = ['高度通用', '偏通用', '均衡', '偏专业', '高度专业']
export const vertical = ['方法主导', '偏方法', '均衡', '偏知识', '知识主导']
export const qualityFields = ['safety', 'completeness', 'actionability', 'maintainability', 'cost_awareness'] as const

export function quadrant(x: number, y: number) {
  if (x < 0 || y < 0 || x > 4 || y > 4) return 'unknown'
  if (x === 2 || y === 2) return 'balanced'
  return y < 2 ? (x < 2 ? 'generalMethod' : 'specificMethod') : (x < 2 ? 'generalKnowledge' : 'specificKnowledge')
}

function object(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? Object.fromEntries(Object.entries(value)) : {}
}

function text(value: unknown) {
  return typeof value === 'string' ? value.trim() : ''
}

function strings(value: unknown) {
  return Array.isArray(value) ? [...new Set(value.map(text).filter(Boolean))] : []
}

/** A card is optional, version-scoped, and may predate dependency annotations. */
export function readEvaluation(metadata?: string | null) {
  if (!metadata) return null
  let root: unknown
  try { root = JSON.parse(metadata) } catch { return null }
  const card = object(object(root).skillCard)
  if (!Object.keys(card).length) return null
  const identity = object(card.identity)
  const source = object(card.source)
  const capabilities = object(card.capability)
  const method = object(capabilities.methodology)
  const domain = object(method.domain_specificity)
  const orientation = object(method.procedural_orientation)
  const x = horizontal.indexOf(text(domain.score))
  const y = vertical.indexOf(text(orientation.score))
  const readiness = text(object(card.dependency).is_ootb)
  const quality = qualityFields.map(field => {
    const item = object(object(card.quality)[field])
    const level = text(item.level)
    return { field, level, score: ['Poor', 'Average', 'Good'].indexOf(level) + 1, reason: text(item.reason) }
  })
  return {
    name: text(identity.name), author: text(identity.author), description: text(identity.description),
    generated: text(card.generated_at), updated: text(source.updated_at), evaluated: text(source.eval_timestamp),
    source: text(source.file_path), key: text(card.card_key), os: strings(object(card.platform).os),
    capabilities: strings(capabilities.special_capability), quality,
    configuredAt: readiness === 'no' ? text(object(root).configuredAt) : '',
    readiness: ['yes', 'no'].includes(readiness) ? readiness : 'unknown',
    x, y, position: quadrant(x, y), domainReason: text(domain.reason), orientationReason: text(orientation.reason),
  }
}

export type Evaluation = NonNullable<ReturnType<typeof readEvaluation>>
