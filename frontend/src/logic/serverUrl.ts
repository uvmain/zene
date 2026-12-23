export function normalizeHttpsServerUrl(value: string): string {
  const url = new URL(value.trim())
  if (url.protocol !== 'https:' || url.username || url.password || url.search || url.hash)
    throw new Error('Enter an HTTPS server URL without credentials, a query, or a fragment.')
  return url.toString().replace(/\/+$/, '')
}
