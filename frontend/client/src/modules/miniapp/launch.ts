import { routeId } from '@/shared/lib/navigation'

export type Provider = 'TELEGRAM' | 'MAX'
type Bridge = {
  initData?: string
  initDataUnsafe?: { start_param?: string }
  ready?: () => void
  expand?: () => void
  requestWriteAccess?: (done: (allowed: boolean) => void) => void
}
type HostWindow = Window & { Telegram?: { WebApp?: Bridge }; WebApp?: Bridge }
export const channelName = { TELEGRAM: 'Telegram', MAX: 'MAX' }

export function destination(payload: string) {
  if (payload === 'orders') return '/orders'
  const match = /^(place|order)_([1-9]\d*)$/.exec(payload)
  if (match && routeId(match[2])) return `/${match[1]}s/${match[2]}`
  if (/^link_[A-Za-z0-9_-]{43}$/.test(payload)) return '/connect'
  return '/'
}

function detect(): Provider | null {
  const fragment = new URLSearchParams(location.hash.slice(1))
  const host = window as HostWindow
  if (fragment.has('tgWebAppData') || fragment.has('tgWebAppVersion') || host.Telegram?.WebApp?.initData) return 'TELEGRAM'
  if (fragment.has('WebAppData') || fragment.has('WebAppVersion') || host.WebApp?.initData) return 'MAX'
  if (history.state?.miniapp === 'TELEGRAM' || history.state?.miniapp === 'MAX') return history.state.miniapp
  return null
}

export const provider = detect()
export function bridge() {
  const host = window as HostWindow
  return provider === 'TELEGRAM' ? host.Telegram?.WebApp : host.WebApp
}

export async function initializeHost() {
  if (!provider) return null
  const resumed = history.state?.miniapp === provider && !location.hash.includes('WebAppData=')
  if (!bridge()?.initData) {
    await new Promise<void>((resolve) => {
      const script = document.createElement('script')
      script.src = provider === 'TELEGRAM' ? 'https://telegram.org/js/telegram-web-app.js' : 'https://st.max.ru/js/max-web-app.js'
      const timeout = setTimeout(resolve, 5000)
      script.onload = script.onerror = () => { clearTimeout(timeout); resolve() }
      document.head.appendChild(script)
    })
  }
  const sdk = bridge()
  sdk?.ready?.()
  sdk?.expand?.()
  const query = new URLSearchParams(location.search)
  const key = provider === 'TELEGRAM' ? 'tgWebAppStartParam' : 'WebAppStartParam'
  const payload = sdk?.initDataUnsafe?.start_param || query.get(key) || ''
  const path = resumed ? location.pathname + location.search : destination(payload)
  return { path, payload, initData: sdk?.initData || '' }
}
