import { routeId } from '@/shared/lib/navigation'

export type Provider = 'TELEGRAM' | 'MAX'
type Bridge = {
  initData?: string
  initDataUnsafe?: { start_param?: string }
  openMaxLink?: (url: string) => void
  openLink?: (url: string) => void
  ready?: () => void
  expand?: () => void
  requestWriteAccess?: (done: (allowed: boolean) => void) => void
}
type HostWindow = Window & {
  Telegram?: { WebApp?: Bridge }
  WebApp?: Bridge
  __APP_CONFIG__?: { maxBotName?: string }
}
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

export function maxChatUrl(name: string | undefined) {
  const username = name?.trim().replace(/^@/, '')
  return username && /^[a-zA-Z0-9_]+$/.test(username) ? `https://max.ru/${username}` : ''
}

const runtimeMaxBotName = typeof window !== 'undefined'
  ? (window as HostWindow).__APP_CONFIG__?.maxBotName
  : undefined

export const maxBotUrl = maxChatUrl(runtimeMaxBotName || import.meta.env.VITE_MAX_BOT_NAME)

// Вызов Bridge должен быть синхронным с нажатием. Обычная ссылка остаётся запасным вариантом.
export function openMessenger(event: MouseEvent, url: string) {
  const sdk = bridge()
  if (!sdk || !provider) return
  const open = provider === 'MAX' && url.startsWith('https://max.ru/') ? sdk.openMaxLink : sdk.openLink
  if (!open) return
  try {
    open.call(sdk, url)
    event.preventDefault()
  } catch { /* Старая версия клиента может не поддерживать метод. */ }
}

export async function initializeHost() {
  if (!provider) return null
  const fragment = new URLSearchParams(location.hash.slice(1))
  const resumed = history.state?.miniapp === provider && !fragment.has(provider === 'MAX' ? 'WebAppData' : 'tgWebAppData')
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
  // WebAppData во фрагменте имеет один внешний слой URL-кодирования.
  // Внутреннюю строку передаём gateway без пересборки, включая порядок параметров и подпись.
  const raw = fragment.getAll('WebAppData')
  const initData = sdk?.initData || (provider === 'MAX' && raw.length === 1 ? raw[0] : '')
  const payload = sdk?.initDataUnsafe?.start_param || new URLSearchParams(initData).get('start_param')
    || fragment.get(key) || query.get(key) || ''
  const path = resumed ? location.pathname + location.search : destination(payload)
  return { path, payload: resumed ? '' : payload, initData }
}
