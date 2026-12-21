import { z } from 'zod'
import { ref } from 'vue'
import { tokenResponseSchema } from '@/shared/api/schemas'
import { useSessionStore } from '@/modules/auth/session'
import { provider, type Provider } from './launch'

const channel = z.enum(['TELEGRAM', 'MAX'])
const sessionResponse = z.discriminatedUnion('state', [
  z.object({ state: z.literal('AUTHENTICATED'), session: tokenResponseSchema }),
  z.object({ state: z.literal('ACCOUNT_REQUIRED'), miniapp_ticket: z.string().min(1), expires_in: z.number() }),
])
const subscribed = z.object({ enabled: z.boolean(), provider: channel.nullable() })
const channels = z.object({ channels: z.array(z.object({ provider: channel, enabled: z.boolean(), linked: z.boolean(), can_notify: z.boolean() })) })

export const ticket = ref('')
export const launchError = ref('')
export let initData = ''
export let pairingCode = ''
export class GatewayError extends Error {
  constructor(readonly code: string) {
    super(code)
  }
}

export async function gateway<T>(path: string, schema: z.ZodType<T>, body?: object, access?: string, method = body ? 'POST' : 'GET') {
  const response = await fetch(`/integrations/v1${path}`, {
    method, credentials: 'same-origin', signal: AbortSignal.timeout(8000),
    headers: { ...(body && { 'Content-Type': 'application/json' }), ...(access && { Authorization: `Bearer ${access}` }) },
    body: body && JSON.stringify(body),
  })
  const data = response.status === 204 ? null : await response.json()
  if (!response.ok) throw new GatewayError(data?.code || 'INTEGRATION_UNAVAILABLE')
  return schema.parse(data)
}

export async function authorized<T>(path: string, schema: z.ZodType<T>, body?: object, method?: string) {
  const session = useSessionStore()
  const context = session.capture()
  await session.ensureFreshToken(10000)
  if (!context || !session.matches(context) || !session.token) throw new GatewayError('SESSION_CHANGED')
  const result = await gateway(path, schema, body, session.token, method)
  if (!session.matches(context)) throw new GatewayError('SESSION_CHANGED')
  return result
}

export function setLaunch(data: string, payload: string) {
  initData = data
  pairingCode = /^link_[-\w]{43}$/.test(payload) ? payload.slice(5) : ''
}

export function clearPairingCode() {
  pairingCode = ''
}

export async function exchange() {
  const session = useSessionStore()
  const generation = session.generation
  ticket.value = ''
  launchError.value = ''
  if (!initData) {
    launchError.value = 'Откройте приложение заново из личного чата с ботом.'
    return
  }
  try {
    const result = await gateway('/auth/miniapp/session', sessionResponse, { provider, init_data: initData })
    if (generation !== session.generation) return
    if (result.state === 'AUTHENTICATED') session.login(result.session, false)
    else ticket.value = result.miniapp_ticket
  } catch (error) {
    if (generation !== session.generation) return
    launchError.value = error instanceof GatewayError && error.code === 'AUTHENTICATION_FAILED'
      ? 'Запуск устарел. Откройте приложение заново из бота.'
      : 'Не удалось войти через мессенджер. Повторите попытку.'
  }
}

export async function registerMiniapp() {
  return gateway('/auth/miniapp/register', tokenResponseSchema, { miniapp_ticket: ticket.value })
}
export async function linkMiniapp(access: string) {
  await gateway('/auth/miniapp/link', z.null(), { miniapp_ticket: ticket.value }, access)
}
export async function listChannels() {
  return (await authorized('/me/bot-channels', channels)).channels
}
export function getSubscription(order: number) {
  return authorized(`/orders/${order}/subscription`, subscribed)
}
export function subscribe(order: number, selected: Provider | null) {
  return authorized(`/orders/${order}/subscription`, subscribed, selected ? { enabled: true, provider: selected } : { enabled: false }, 'PUT')
}
