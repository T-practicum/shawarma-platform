type Diagnostic = { operation: string; kind: string; status: number | null; unknown: boolean }
const recent: Diagnostic[] = []
export function recordDiagnostic(event: Diagnostic) {
  recent.push(event)
  if (recent.length > 20) recent.shift()
  if (typeof window !== 'undefined') window.dispatchEvent(new CustomEvent('client-api-error', { detail: event }))
}
export function getRecentDiagnostics(): readonly Diagnostic[] { return [...recent] }
