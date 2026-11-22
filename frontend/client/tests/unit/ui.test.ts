import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, ref } from 'vue'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { api, ApiError } from '@/shared/api/client'
import { queryClient } from '@/shared/api/cache'
import type { Cart, MenuItem } from '@/shared/api/schemas'
import { useSessionStore } from '@/modules/auth/session'
import { useDraftStore } from '@/modules/catalog/draft'
import { useCartCommands } from '@/modules/cart/commands'
import { useSelectionActions } from '@/shared/ui/useSelectionActions'
import AuthPage from '@/modules/auth/AuthPage.vue'
import AppDialog from '@/shared/ui/AppDialog.vue'
import { reloadError, requestSafeReload, updateAvailable } from '@/app/update'
import { markerKey } from '@/modules/checkout/marker'

const emptyCart: Cart = { cart_id: null, place_id: null, items: [], total_amount: 0, updated_at: null }
const dish: MenuItem = { id: 12, name: 'Классическая', description: 'Курица и овощи', category: 'SHAWARMA', base_price: 270, is_available: true, modifiers: [{ id: 102, name: 'Сыр', type: 'ADDON', price: 30, is_available: true }] }
function token() {
  return { access_token: `eyJhbGciOiJIUzI1NiJ9.${Buffer.from(JSON.stringify({ user_id: 7, name: 'Иван', role: 'ROLE_CUSTOMER', exp: Math.floor(Date.now() / 1000) + 3600 })).toString('base64url')}.signature`, token_type: 'Bearer' as const, expires_in: 3600 }
}
const Page = defineComponent({ render: () => h('div') })
let wrappers: VueWrapper[]
let session: ReturnType<typeof useSessionStore>
beforeEach(() => {
  vi.restoreAllMocks()
  localStorage.clear(); sessionStorage.clear(); queryClient.clear()
  setActivePinia(createPinia())
  session = useSessionStore()
  session.logout()
  reloadError.value = null; updateAvailable.value = false
  wrappers = []
})
afterEach(() => {
  wrappers.forEach(wrapper => wrapper.unmount())
  session.logout(); queryClient.clear(); vi.restoreAllMocks()
  document.body.innerHTML = ''
})
async function setupRouter(path: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:pathMatch(.*)*', component: Page }] })
  await router.push(path); await router.isReady()
  return router
}
async function selection(path = '/places/1/items/12?category=SHAWARMA') {
  const router = await setupRouter(path)
  let actions!: ReturnType<typeof useSelectionActions>
  wrappers.push(mount(defineComponent({ setup() { actions = useSelectionActions(); return () => h('div') } }), { global: { plugins: [router] } }))
  return { actions, router, commands: useCartCommands(), draft: useDraftStore() }
}

describe('выбор блюда и вход', () => {
  it('сохраняет выбор гостя и не отправляет добавление после самого входа', async () => {
    const { actions, router, commands, draft } = await selection()
    const add = vi.spyOn(commands, 'add').mockResolvedValue(emptyCart)
    const read = vi.spyOn(api, 'getCart').mockResolvedValue(emptyCart)
    await actions.requestAdd(1, dish, [102], 2)
    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.returnTo).toBe('/places/1/items/12?category=SHAWARMA')
    expect(draft.modifierIds).toEqual([102]); expect(draft.quantity).toBe(2)
    expect(add).not.toHaveBeenCalled(); expect(read).not.toHaveBeenCalled()
    session.login(token())
    await flushPromises()
    expect(add).not.toHaveBeenCalled()
    await actions.requestAdd(1, dish, draft.modifierIds, draft.quantity)
    expect(add).toHaveBeenCalledTimes(1)
    expect(add).toHaveBeenCalledWith(1, { menu_item_id: 12, quantity: 2, selected_modifiers: [{ modifier_id: 102 }] })
  })

  it('не очищает чужую точку без подтверждения и объясняет отказ после очистки', async () => {
    session.login(token())
    const { actions, commands } = await selection()
    vi.spyOn(api, 'getCart').mockResolvedValue({ cart_id: 9, place_id: 2, updated_at: '2026-11-18T10:00:00Z', total_amount: 270, items: [{ item_id: 90, menu_item_id: 12, dish_name: 'Классическая', quantity: 1, selected_modifiers: [], is_available: true, subtotal: 270 }] })
    vi.spyOn(api, 'getPlace').mockResolvedValue({ id: 2, name: 'Вторая точка', address: 'Улица, 2', status: 'OPEN', opening_time: '09:00', closing_time: '23:00' })
    const clear = vi.spyOn(commands, 'clear').mockResolvedValue()
    const add = vi.spyOn(commands, 'add').mockRejectedValue(new ApiError('Блюдо недоступно', { kind: 'http', status: 409, code: 'ITEM_UNAVAILABLE' }))
    await actions.requestAdd(1, dish, [102], 1)
    expect(actions.dialogOpen.value).toBe(true)
    expect(clear).not.toHaveBeenCalled(); expect(add).not.toHaveBeenCalled()
    await actions.replaceCart()
    expect(clear).toHaveBeenCalledTimes(1); expect(add).toHaveBeenCalledTimes(1)
    expect(actions.error.value).toContain('Корзина очищена. Блюдо не добавлено.')
    expect(actions.dialogOpen.value).toBe(false)
  })
})

describe('форма авторизации', () => {
  async function auth(path = '/register') {
    const router = await setupRouter(path)
    const wrapper = mount(AuthPage, { global: { plugins: [router] } })
    wrappers.push(wrapper)
    return { wrapper, router }
  }
  it('считает символы Unicode, сохраняя пароль без усечения', async () => {
    const { wrapper } = await auth()
    const register = vi.spyOn(api, 'register')
    await wrapper.get('#customer-name').setValue('Иван')
    await wrapper.get('#customer-phone').setValue('+7 999 123-45-67')
    await wrapper.get('#customer-password').setValue('😀😀😀😀')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.text()).toContain('Пароль должен содержать не меньше 8 символов')
    expect(register).not.toHaveBeenCalled()
  })
  it('нормализует телефон для API и сохраняет пробелы пароля', async () => {
    const { wrapper, router } = await auth('/register?returnTo=%2Fplaces%2F1%2Fitems%2F12')
    const register = vi.spyOn(api, 'register').mockResolvedValue({ user_id: 7, name: 'Иван', phone: '+79991234567', created_at: '2026-11-18T10:00:00Z' })
    const login = vi.spyOn(api, 'login').mockResolvedValue(token())
    await wrapper.get('#customer-name').setValue('Иван')
    await wrapper.get('#customer-phone').setValue('8 (999) 123-45-67')
    await wrapper.get('#customer-password').setValue(' Pass1234 ')
    await wrapper.get('form').trigger('submit'); await flushPromises()
    expect(register).toHaveBeenCalledWith({ name: 'Иван', phone: '+79991234567', password: ' Pass1234 ' }, expect.any(AbortSignal))
    expect(login).toHaveBeenCalledWith({ phone: '+79991234567', password: ' Pass1234 ' }, expect.any(AbortSignal))
    expect(router.currentRoute.value.path).toBe('/places/1/items/12')
  })
  it('после успешной регистрации и сбоя входа предлагает вход, а не повторную регистрацию', async () => {
    const { wrapper, router } = await auth()
    const register = vi.spyOn(api, 'register').mockResolvedValue({ user_id: 7, name: 'Иван', phone: '+79991234567', created_at: '2026-11-18T10:00:00Z' })
    vi.spyOn(api, 'login').mockRejectedValue(new ApiError('Нет связи', { kind: 'network' }))
    await wrapper.get('#customer-name').setValue('Иван')
    await wrapper.get('#customer-phone').setValue('+79991234567')
    await wrapper.get('#customer-password').setValue('Pass1234')
    await wrapper.get('form').trigger('submit'); await flushPromises()
    expect(register).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.path).toBe('/login')
    expect(wrapper.text()).toContain('Аккаунт создан. Войдите, чтобы продолжить.')
    expect(wrapper.get('#customer-phone').element).toHaveProperty('value', '+79991234567')
  })
})

describe('диалог подтверждения', () => {
  it('выбирает безопасное начальное действие и возвращает фокус инициатору', async () => {
    const show = HTMLDialogElement.prototype.showModal
    const close = HTMLDialogElement.prototype.close
    HTMLDialogElement.prototype.showModal = function () { this.setAttribute('open', '') }
    HTMLDialogElement.prototype.close = function () { this.removeAttribute('open') }
    const trigger = document.createElement('button'); document.body.append(trigger); trigger.focus()
    const open = ref(false)
    const wrapper = mount(defineComponent({ setup: () => () => h(AppDialog, { open: open.value, title: 'Заменить корзину?', confirmLabel: 'Заменить', 'onUpdate:open': (value: boolean) => { open.value = value } }) }), { attachTo: document.body })
    wrappers.push(wrapper)
    try {
      open.value = true; await flushPromises()
      expect(document.activeElement?.textContent).toBe('Оставить как есть')
      await wrapper.get('[aria-label="Закрыть"]').trigger('click'); await flushPromises()
      expect(open.value).toBe(false)
      expect(document.activeElement).toBe(trigger)
    } finally { wrapper.unmount(); wrappers.splice(wrappers.indexOf(wrapper), 1); HTMLDialogElement.prototype.showModal = show; HTMLDialogElement.prototype.close = close }
  })
})

describe('безопасное обновление страницы', () => {
  it('оставляет выбранные опции в памяти, если запись черновика недоступна', () => {
    const draft = useDraftStore()
    draft.setDraft({ placeId: 1, itemId: 12, modifierIds: [102], quantity: 2 })
    const original = Storage.prototype.setItem
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (this: Storage, key: string, value: string) {
      if (key.endsWith(':draft')) throw new DOMException('Blocked', 'QuotaExceededError')
      original.call(this, key, value)
    })
    expect(requestSafeReload()).toBe(false)
    expect(reloadError.value).toContain('Не удалось сохранить выбранные опции')
    expect(draft.modifierIds).toEqual([102]); expect(draft.quantity).toBe(2)
  })

  it('не сбрасывает повреждённый маркер и не разрешает обновление без его чтения', () => {
    session.login(token())
    localStorage.setItem(markerKey(7), '{broken')
    expect(requestSafeReload()).toBe(false)
    expect(reloadError.value).toContain('Не удалось прочитать состояние оформления')
    expect(localStorage.getItem(markerKey(7))).toBe('{broken')
  })
})
