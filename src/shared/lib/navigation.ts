export function safeReturnPath(value: unknown, fallback = '/'): string {
  if (typeof value !== 'string' || !value.startsWith('/') || value.startsWith('//') || value.includes('\\')) return fallback
  try {
    const target = new URL(value, 'https://client.local')
    if (target.origin !== 'https://client.local' || /^\/(?:login|register)(?:\/|$)/.test(target.pathname)) return fallback
    return target.pathname + target.search + target.hash
  } catch { return fallback }
}
export function routeId(value: unknown): number | null {
  if (typeof value !== 'string' || !/^[1-9]\d*$/.test(value)) return null
  const id = Number(value)
  return Number.isSafeInteger(id) ? id : null
}
