import { describe, expect, it } from 'vitest'
import { horizontal, quadrant, readEvaluation, vertical } from './evaluation'

describe('versioned skill cards', () => {
  it('does not infer readiness for legacy or damaged metadata', () => {
    for (const value of [undefined, '{}', '{', 'null']) expect(readEvaluation(value)).toBeNull()
    for (const value of ['yes', 'no', 'other', true, undefined]) {
      const result = readEvaluation(JSON.stringify({ skillCard: { dependency: { is_ootb: value } } }))
      expect(result?.readiness).toBe(value === 'yes' || value === 'no' ? value : 'unknown')
    }
  })
  it('keeps all 25 independent positions including both axes', () => {
    const counts: Record<string, number> = {}
    horizontal.forEach((domain, x) => vertical.forEach((orientation, y) => {
      const result = readEvaluation(JSON.stringify({ skillCard: { capability: { methodology: {
        domain_specificity: {score:domain}, procedural_orientation: {score:orientation},
      } } } }))
      expect(result).toMatchObject({ x, y })
      const position = quadrant(x,y)
      counts[position] = (counts[position] ?? 0) + 1
    }))
    expect(counts).toEqual({ generalKnowledge:4, specificKnowledge:4, specificMethod:4, generalMethod:4, balanced:9 })
    expect(quadrant(4,0)).toBe('specificMethod')
    expect(quadrant(-1,1)).toBe('unknown')
  })
  it('preserves raw assessment reasons and distinguishes missing ratings from poor ones', () => {
    const result = readEvaluation(JSON.stringify({skillCard:{quality:{
      safety:{level:'Good',reason:'explanation'},completeness:{level:'Average'},actionability:{level:'Poor'},
    }}}))
    expect(result?.quality.map(item => item.score)).toEqual([3,2,1,0,0])
    expect(result?.quality[0].reason).toBe('explanation')
  })
})
