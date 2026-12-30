import type { components } from '@/api/generated/schema'
import { qualityFields } from '@/features/skill/evaluation'

export type SkillFilters = components['schemas']['SkillSearchFilters']
export type SupportedOs = NonNullable<SkillFilters['supportedOs']>[number]
export const supportedSystems = ['win', 'linux', 'macos', 'Android', 'ios', 'HarmonyOS'] as const satisfies readonly SupportedOs[]

export function withOperatingSystem(value: SkillFilters, os?: SkillFilters['os']): SkillFilters {
  return { ...value, os, supportedOs: os === 'nonUniversal' ? value.supportedOs : undefined }
}

export function toggleSystem(value: SkillFilters, system: SupportedOs): SkillFilters {
  const selected = toggle(value.supportedOs, system)
  return { ...value, supportedOs: selected.length ? supportedSystems.filter(os => selected.includes(os)) : undefined }
}

export type GradeRule = components['schemas']['DiscoveryGradeRule']
export type Grade = NonNullable<GradeRule['min']>
export type Dimension = typeof qualityFields[number]
export const grades: Grade[] = ['Poor', 'Average', 'Good']

// Router JSON is untrusted. Keep enum and dictionary validation on the server.
function record(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
}
const strings = (value: unknown) => Array.isArray(value) && value.length > 0 && value.every(v => typeof v === 'string' && v.trim())

export function readFilterParams(value: unknown): SkillFilters | undefined {
  if (value === undefined) return undefined
  if (!record(value) || !Object.entries(value).every(([key, v]) => {
    if (key === 'supportedOs') {
      return value.os === 'nonUniversal' && Array.isArray(v) && v.length > 0 &&
        v.every(os => supportedSystems.includes(os)) && new Set(v).size < supportedSystems.length
    }
    if (key === 'ootb' || key === 'os') return typeof v === 'string' && !!v
    if (['labels', 'capabilities', 'domain', 'orientation'].includes(key)) return strings(v)
    return key === 'quality' && record(v) && Object.entries(v).every(([field, rule]) =>
      qualityFields.some(name => name === field) && record(rule) && Object.keys(rule).length === 1 &&
      (typeof rule.min === 'string' || strings(rule.in)))
  })) throw new Error('Invalid search filters')
  const filters = value as SkillFilters
  if (!filters.supportedOs) return filters
  return { ...filters, supportedOs: supportedSystems.filter(os => filters.supportedOs?.includes(os)) }
}

export function toggle<T extends string>(values: T[] = [], value: T): T[] {
  return values.includes(value) ? values.filter(v => v !== value) : [...values, value]
}

export function withGrade(filters: SkillFilters, field: Dimension, rule?: GradeRule): SkillFilters {
  const quality = { ...filters.quality }
  if (rule?.min || rule?.in?.length) quality[field] = rule
  else delete quality[field]
  return { ...filters, quality: Object.keys(quality).length ? quality : undefined }
}

// Persist only applied constraints. A single category keeps the original shareable ?label= URL.
export function filterParams(filters: SkillFilters): { label: string; filters?: SkillFilters } {
  const clean = Object.fromEntries(Object.entries(filters)
    .filter(([, value]) => value && (!Array.isArray(value) || value.length > 0))
    .map(([key, value]) => [key, Array.isArray(value) ? [...new Set(value)].sort() : value])) as SkillFilters
  if (clean.os !== 'nonUniversal') delete clean.supportedOs
  else if (clean.supportedOs) clean.supportedOs = supportedSystems.filter(os => clean.supportedOs?.includes(os))
  if (!Object.keys(clean).length) return { label: '' }
  if (Object.keys(clean).length === 1 && clean.labels?.length === 1) return { label: clean.labels[0] }
  return { label: '', filters: clean }
}

export function combineFilters(label: string, filters?: SkillFilters): SkillFilters {
  return label ? { ...filters, labels: [...new Set([label, ...(filters?.labels ?? [])])] } : filters ?? {}
}
