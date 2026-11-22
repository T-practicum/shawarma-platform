export const environment = import.meta.env.MODE
export function readStorage(storage: 'local' | 'session', key: string): string | null {
  try { return (storage === 'local' ? globalThis.localStorage : globalThis.sessionStorage).getItem(key) } catch { return null }
}
export function inspectStorage(storage: 'local' | 'session', key: string): { accessible: true; value: string | null } | { accessible: false; value: null } {
  try { return { accessible: true, value: (storage === 'local' ? globalThis.localStorage : globalThis.sessionStorage).getItem(key) } } catch { return { accessible: false, value: null } }
}
export function writeStorage(storage: 'local' | 'session', key: string, value: string | null): boolean {
  try {
    const target = storage === 'local' ? globalThis.localStorage : globalThis.sessionStorage
    if (value === null) target.removeItem(key)
    else target.setItem(key, value)
    return target.getItem(key) === value
  } catch { return false }
}
