import { lazy, Suspense, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Check, Copy, FolderOpen } from 'lucide-react'
import { Button } from '@/shared/ui/button'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/shared/ui/tabs'
import { useCopyToClipboard } from '@/shared/lib/clipboard'
import { resolvePublicRegistryUrl } from '@/shared/lib/registry-url'

const CommandDownload = lazy(() => import('./command-download').then(module => ({ default: module.CommandDownload })))

interface InstallCommandProps {
  skillId?: number
  obsDirectory?: string | null
  restricted?: boolean
  analyticsId?: string
  skillhubAnalyticsId?: string
  clawhubAnalyticsId?: string
  namespace: string
  slug: string
  version?: string
}

export function buildInstallTarget(namespace: string, slug: string): string {
  return namespace === 'global' ? slug : `${namespace}--${slug}`
}

export function buildSkillhubCoordinate(namespace: string, slug: string): string {
  return `@${namespace}/${slug}`
}

/** Restrict copied commands to version tokens that are safe across common shells. */
export function isPortableSkillVersion(value: string): boolean {
  return /^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$/.test(value)
}

export function getBaseUrl(): string {
  if (typeof window === 'undefined') {
    return ''
  }
  const runtimeConfig = window.__SKILLHUB_RUNTIME_CONFIG__
  return resolvePublicRegistryUrl(
    runtimeConfig?.appBaseUrl,
    `${window.location.protocol}//${window.location.host}`,
  )
}

export function buildInstallCommand(namespace: string, slug: string, baseUrl: string): string {
  const installTarget = buildInstallTarget(namespace, slug)
  return `npx clawhub install ${installTarget} --registry ${baseUrl}`
}

export function buildSkillhubInstallCommand(
  namespace: string,
  slug: string,
  baseUrl: string,
  version?: string,
): string {
  if (version && !isPortableSkillVersion(version)) {
    return ''
  }
  const coordinate = buildSkillhubCoordinate(namespace, slug)
  const versionArg = version ? ` --version ${version}` : ''
  return `npx @astron-team/skillhub@latest install ${coordinate}${versionArg} --registry ${baseUrl}`
}

interface CommandBlockProps {
  analyticsId?: string
  command: string
}

const installMethodTabTriggerClass =
  "relative border-b-0 px-1 py-2 text-xs after:absolute after:bottom-[-1px] after:left-1/2 after:h-0.5 after:w-6 after:-translate-x-1/2 after:rounded-full after:bg-transparent after:content-[''] data-[state=active]:after:bg-primary"

function CommandBlock({ command, analyticsId }: CommandBlockProps) {
  const { t } = useTranslation()
  const [copied, copy] = useCopyToClipboard()

  const handleCopy = async () => {
    try {
      await copy(command)
    } catch (err) {
      console.error('Failed to copy:', err)
    }
  }

  return (
    <div className="relative overflow-hidden rounded-xl border border-border/60 bg-muted/50">
      <Button
        data-analytics-id={analyticsId}
        type="button"
        variant="ghost"
        size="icon"
        onClick={handleCopy}
        title={copied ? t('copyButton.copied') : t('copyButton.copy')}
        aria-label={copied ? t('copyButton.copied') : t('copyButton.copy')}
        className="absolute right-2 top-2 z-10 h-8 w-8 rounded-md bg-background/80 backdrop-blur hover:bg-background"
      >
        {copied ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
      </Button>
      <pre className="px-4 py-3 pr-14 whitespace-pre-wrap break-all">
        <code className="font-mono text-[13px] leading-relaxed text-foreground whitespace-pre-wrap break-all sm:text-sm">
          {command}
        </code>
      </pre>
    </div>
  )
}

function ObsDirectory({ uri }: { uri: string }) {
  const { t } = useTranslation()
  const [copied, copy] = useCopyToClipboard()
  const [failed, setFailed] = useState(false)

  const handleCopy = async () => {
    setFailed(false)
    try {
      await copy(uri)
    } catch {
      setFailed(true)
    }
  }

  return (
    <section aria-label={t('skillDetail.obsDirectory')} className="min-w-0 space-y-1.5 border-t border-border/60 pt-3">
      <div className="flex items-center justify-between gap-2">
        <h3 className="flex items-center gap-1.5 text-sm font-medium">
          <FolderOpen aria-hidden="true" className="h-4 w-4 text-muted-foreground" />
          {t('skillDetail.obsDirectory')}
        </h3>
        <Button type="button" size="sm" variant="ghost" className="h-8 gap-1.5 px-2 text-xs"
          onClick={handleCopy} aria-label={t(copied ? 'copyButton.copied' : 'skillDetail.copyObsDirectory')}>
          {copied ? <Check aria-hidden="true" size={14} /> : <Copy aria-hidden="true" size={14} />}
          <span aria-live="polite">{t(copied ? 'copyButton.copied' : 'copyButton.copy')}</span>
        </Button>
      </div>
      <code dir="ltr" className="block select-all break-all rounded-lg bg-muted/50 px-3 py-2.5 font-mono text-[13px] leading-5 text-foreground">
        {uri}
      </code>
      {failed && <p role="alert" className="text-xs text-destructive">{t('skillDetail.obsCopyFailed')}</p>}
      <p className="text-xs leading-5 text-muted-foreground">{t('skillDetail.obsDirectoryHint')}</p>
    </section>
  )
}

export function InstallCommand({ namespace, slug, version, skillId, obsDirectory, restricted, analyticsId, skillhubAnalyticsId, clawhubAnalyticsId }: InstallCommandProps) {
  const { t } = useTranslation()
  const baseUrl = useMemo(() => getBaseUrl(), [])
  const clawhubCommand = useMemo(() => buildInstallCommand(namespace, slug, baseUrl), [baseUrl, namespace, slug])
  const skillhubCommand = useMemo(
    () => buildSkillhubInstallCommand(namespace, slug, baseUrl, version),
    [baseUrl, namespace, slug, version],
  )

  return (
    <Tabs defaultValue="skillhub" className="space-y-3">
      <TabsList className="w-full flex-wrap gap-x-3 gap-y-1 border-border/70 bg-transparent p-0 text-xs">
        <TabsTrigger data-analytics-id={skillhubAnalyticsId} value="skillhub" className={installMethodTabTriggerClass}>
          {t('skillDetail.installMethodSkillhub')}
        </TabsTrigger>
        <TabsTrigger data-analytics-id={clawhubAnalyticsId} value="clawhub" className={installMethodTabTriggerClass}>
          {t('skillDetail.installMethodClawhub')}
        </TabsTrigger>
        {skillId && version && <TabsTrigger value="command" className={installMethodTabTriggerClass}>{t('evaluation.command')}</TabsTrigger>}
      </TabsList>
      {skillId && version && <TabsContent value="command">
        <Suspense fallback={<span role="status">{t('common.loading')}</span>}>
          <CommandDownload key={`${skillId}/${version}`} namespace={namespace} slug={slug} skillId={skillId} version={version} restricted={!!restricted} />
        </Suspense>
      </TabsContent>}
      <TabsContent value="skillhub">
        {skillhubCommand
          ? <CommandBlock analyticsId={analyticsId} command={skillhubCommand} />
          : <p role="alert" className="text-sm text-destructive">{t('skillDetail.installCommandUnsafeVersion')}</p>}
      </TabsContent>
      <TabsContent value="clawhub">
        <CommandBlock analyticsId={analyticsId} command={clawhubCommand} />
      </TabsContent>
      {obsDirectory && <ObsDirectory key={obsDirectory} uri={obsDirectory} />}
    </Tabs>
  )
}
