/** Only the configured deployment may set the token destination in published examples. */
export function renderApiGuide(template: string, publicUrl?: string) {
  if (!publicUrl) return template
  const url = new URL(publicUrl)
  if (url.protocol !== 'https:' || url.username || url.password || url.search || url.hash ||
      !/^\/[a-zA-Z0-9_./-]*$/.test(url.pathname)) {
    throw new Error('Invalid HTTPS base URL for the discovery guide')
  }
  return template.split('https://registry.example').join(url.href.replace(/\/+$/, ''))
}
