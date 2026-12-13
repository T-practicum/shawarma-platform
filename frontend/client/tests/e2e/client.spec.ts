import { expect, test, type Locator, type Page } from '@playwright/test'
import { FixtureBackend, demoPhone, demoPassword } from '../../src/mocks/model'
import type { Order } from '../../src/shared/api/schemas'

async function installBackend(page: Page, backend: FixtureBackend) {
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const response = await backend.handle(new Request(request.url(), { method: request.method(), headers: request.headers(), body: request.postData() || undefined }))
    await route.fulfill({ status: response.status, headers: Object.fromEntries(response.headers.entries()), body: response.status === 204 ? undefined : await response.text() })
  })
}
async function login(page: Page) {
  await page.getByLabel('Телефон', { exact: true }).fill(demoPhone)
  await page.getByLabel('Пароль', { exact: true }).fill(demoPassword)
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
}
function completedOrder(orderId: number): Order {
  return {
    order_id: orderId, place_id: 1, status: 'COMPLETED', order_type: 'PICKUP', customer_name: 'Иван',
    subtotal_amount: 270, discount_amount: 0, total_amount: 270, created_at: '2026-11-18T12:00:00Z', completed_at: '2026-11-18T12:20:00Z', review: null,
    items: [{ dish_name: 'Шаурма классическая', quantity: 1, base_price: 270, subtotal: 270 }],
  }
}
async function addClassic(page: Page) {
  await page.goto('/places/1/items/12')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page).toHaveURL(/\/login/)
  await login(page)
  await expect(page).toHaveURL(/\/places\/1\/items\/12/)
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  await page.goto('/cart')
  await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeEnabled()
}

test('catalog loads published photos and preserves frames for missing place and dish photos', async ({ page }) => {
  const backend = new FixtureBackend()
  const published = '/api/v1/media/58c656af-778f-4c21-940b-fc5645f18e98'
  const missing = '/api/v1/media/9a6f93a0-2ec9-4d95-96ff-0997407629f9'
  const portrait = { url: published, width: 320, height: 640 }
  backend.places[0]!.photo = portrait
  backend.places[1]!.photo = { ...portrait, url: missing }
  const dishes = backend.menus.get(1)!
  dishes[0]!.photo = portrait
  dishes[1]!.photo = { url: missing, width: 152, height: 132 }
  await installBackend(page, backend)
  await page.route(`**${published}`, route => route.fulfill({
    contentType: 'image/svg+xml',
    body: '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="640"><rect width="320" height="640" fill="#ddd"/></svg>',
  }))
  await page.route(`**${missing}`, route => route.fulfill({ status: 404 }))

  async function expectPhotoToFillFrame(image: Locator) {
    await expect(image).toHaveCSS('object-fit', 'cover')
    await expect.poll(() => image.evaluate((img: HTMLImageElement) => {
      const frame = img.parentElement!.getBoundingClientRect()
      const bounds = img.getBoundingClientRect()
      return img.naturalHeight > 0 && bounds.width === frame.width && bounds.height === frame.height
    })).toBe(true)
  }

  await page.goto('/')
  const placeFrames = page.locator('.place-card__photo')
  const placeImage = placeFrames.first().locator('img')
  await expect(placeImage).toHaveAttribute('src', new RegExp(`${published}$`))
  await expectPhotoToFillFrame(placeImage)
  await placeFrames.nth(1).scrollIntoViewIfNeeded()
  await expect(placeFrames.nth(1).locator('svg')).toBeVisible()
  const cover = (await placeFrames.first().boundingBox())!
  const missingCover = (await placeFrames.nth(1).boundingBox())!
  expect(missingCover.width).toBeCloseTo(cover.width, 0)
  expect(missingCover.height).toBeCloseTo(cover.height, 0)
  expect(cover.width / cover.height).toBeCloseTo(2, 1)
  await page.goto('/places/1')
  await expect(page.locator('.place-intro img')).toHaveAttribute('src', new RegExp(`${published}$`))
  await expectPhotoToFillFrame(page.locator('.place-intro img'))
  const menuImages = page.locator('.menu-card__art img')
  await expect(menuImages.first()).toHaveAttribute('src', new RegExp(`${published}$`))
  await expectPhotoToFillFrame(menuImages.first())
  await menuImages.nth(1).scrollIntoViewIfNeeded()
  await expect(menuImages.nth(1)).toHaveAttribute('src', '/images/menu/shawarma.svg')
  const frames = page.locator('.menu-card__art')
  const publishedFrame = (await frames.first().boundingBox())!
  const fallbackFrame = (await frames.nth(1).boundingBox())!
  expect(fallbackFrame.width).toBeCloseTo(publishedFrame.width, 0)
  expect(fallbackFrame.height).toBeCloseTo(publishedFrame.height, 0)
  await page.goto('/places/1/items/12')
  const dishImage = page.locator('.item-overview__art img')
  await expect(dishImage).toHaveAttribute('alt', '')
  await expectPhotoToFillFrame(dishImage)
})

test('menu shows an add refusal beside the dish and keeps keyboard focus', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await page.goto('/login?returnTo=/places/1')
  await login(page)
  const lemonade = page.getByRole('article').filter({ has: page.getByRole('heading', { name: 'Лимонад' }) })
  const add = lemonade.getByRole('button', { name: 'Добавить Лимонад' })
  await add.focus()
  backend.menus.get(1)!.find(item => item.name === 'Лимонад')!.is_available = false
  await add.press('Enter')
  await expect(lemonade.getByRole('alert')).toHaveText('Блюдо или выбранная опция сейчас недоступны')
  await expect(add).toBeFocused()
  expect(backend.state.carts[7]).toBeUndefined()
})

test('promo validation leaves the cart intact and a full discount reaches checkout', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.promoDiscounts.set('FREE100', 100)
  await installBackend(page, backend)
  await addClassic(page)
  await page.setViewportSize({ width: 320, height: 800 })
  const input = page.getByLabel('Промокод', { exact: true })
  const apply = page.getByRole('button', { name: 'Применить', exact: true })
  const orderButton = page.getByRole('button', { name: /Заказать ·/ })
  await input.fill('Неверно')
  await apply.click()
  await expect(input).toHaveAttribute('aria-invalid', 'true')
  await input.fill('unknown')
  await apply.click()
  await expect(page.getByText('Промокод не подходит к этому заказу или больше не действует')).toBeVisible()
  await expect(orderButton).toBeDisabled()

  await input.fill('  free100  ')
  await input.press('Enter')
  await expect(input).toHaveValue('FREE100')
  await expect(orderButton).toHaveText(/0\s*₽/)
  await page.getByRole('button', { name: /Увеличить количество/ }).click()
  await expect(page.getByText('Корзина обновилась. Примените промокод ещё раз')).toBeVisible()
  await expect(orderButton).toBeDisabled()
  await apply.click()
  await expect(orderButton).toBeEnabled()
  await expect(page.getByText('К оплате 0 ₽. Заказ выдадут без оплаты')).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  expect(backend.state.carts[7]?.items[0]?.quantity).toBe(2)
  expect(backend.createCount).toBe(0)

  await orderButton.click()
  await expect(page).toHaveURL('/orders/105')
  await expect(page.getByText('Самовывоз. Без оплаты.')).toBeVisible()
  await expect(page.getByText('Скидка по промокоду')).toBeVisible()
  await page.reload()
  await expect(page.getByText('Самовывоз. Без оплаты.')).toBeVisible()
  expect(backend.state.orders[7]?.[0]).toMatchObject({ subtotal_amount: 540, discount_amount: 540, total_amount: 0 })
  expect(backend.createCount).toBe(1)
})

test('changed promo price and final promo refusal require the customer to confirm again', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await addClassic(page)
  const input = page.getByLabel('Промокод', { exact: true })
  const apply = page.getByRole('button', { name: 'Применить', exact: true })
  const orderButton = page.getByRole('button', { name: /Заказать ·/ })
  await input.fill('SHAWARMA10')
  await apply.click()
  await expect(orderButton).toHaveText(/243\s*₽/)
  backend.promoDiscounts.set('SHAWARMA10', 20)
  await orderButton.click()
  await expect(page.getByText('Сумма со скидкой изменилась. Примените промокод ещё раз')).toBeVisible()
  await expect(orderButton).toBeDisabled()
  expect(backend.createCount).toBe(0)
  await apply.click()
  await expect(orderButton).toHaveText(/216\s*₽/)

  await page.route('**/api/v1/orders', async route => {
    expect(route.request().postDataJSON()).toEqual({ promo_code: 'SHAWARMA10' })
    backend.promoDiscounts.delete('SHAWARMA10')
    await route.fallback()
  }, { times: 1 })
  await orderButton.click()
  await expect(page.getByText('Промокод не подходит к этому заказу или больше не действует')).toBeVisible()
  await expect(page.getByText('Проверяем, оформился ли заказ')).toHaveCount(0)
  await expect(orderButton).toBeDisabled()
  expect(backend.state.carts[7]?.items).toHaveLength(1)
  await page.getByRole('button', { name: 'Убрать промокод' }).click()
  await expect(orderButton).toHaveText(/270\s*₽/)
  await orderButton.click()
  await expect(page).toHaveURL('/orders/105')
  expect(backend.state.orders[7]?.[0]?.total_amount).toBe(270)
})

test('guest selection survives login; explicit add creates one order; kitchen status is readable', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend)
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  await page.goto('/places/1')
  await page.getByRole('heading', { name: 'Шаурма у Вуза', exact: true }).waitFor()
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({ path: test.info().outputPath('menu.png'), fullPage: true })
  await page.goto('/places/1/items/12')
  await page.getByLabel('Халапеньо').check()
  await page.getByRole('button', { name: /Увеличить количество/ }).click()
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await login(page)
  await expect(page.getByLabel('Халапеньо')).toBeChecked()
  expect(backend.state.carts[7]).toBeUndefined()
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  expect(backend.state.carts[7]!.items[0]!.quantity).toBe(2)
  await page.goto('/cart')
  await page.getByRole('button', { name: /Заказать ·/ }).waitFor()
  await page.screenshot({ path: test.info().outputPath('cart.png'), fullPage: true })
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page).toHaveURL('/orders/105')
  await expect(page.getByRole('heading', { name: 'Заказ принят', exact: true })).toBeVisible()
  const order = backend.state.orders[7]![0]!
  order.status = 'READY'; order.ready_at = new Date().toISOString()
  await page.getByRole('button', { name: 'Обновить состояние заказа' }).click()
  await expect(page.getByRole('heading', { name: 'Можно забирать', exact: true })).toBeVisible()
  await expect(page.getByText('К оплате на кассе', { exact: true })).toBeVisible()
  await expect(page.getByText('Уфа, ул. Заки Валиди, 32', { exact: true })).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('ready.png'), fullPage: true })
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Можно забирать', exact: true })).toBeVisible()
  await page.goto('/orders')
  await expect(page.getByRole('heading', { name: 'Заказ №105', exact: true })).toHaveCount(1)
  expect(backend.createCount).toBe(1)
})

test('completed order history loads more and saves a review from the order detail', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = Array.from({ length: 21 }, (_, index) => completedOrder(125 - index))
  await installBackend(page, backend)
  await page.goto('/orders')
  await login(page)
  await expect(page).toHaveURL('/orders')
  await page.setViewportSize({ width: 320, height: 800 })
  const reviewLink = page.getByRole('link', { name: 'Оставить отзыв о заказе №105', exact: true })
  await expect(reviewLink).toHaveCount(0)
  await page.getByRole('button', { name: 'Показать ещё', exact: true }).click()
  await expect(reviewLink).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await reviewLink.click()
  await expect(page).toHaveURL('/orders/105#review')
  await expect(page.getByRole('heading', { name: 'Как вам заказ?' })).toBeFocused()
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  await expect(page.getByRole('radio', { name: '1 из 5' })).toBeFocused()
  await page.getByRole('radio', { name: '5 из 5' }).press('Space')
  const comment = page.getByRole('textbox', { name: /Комментарий/ })
  await comment.fill('🍋'.repeat(501))
  await expect(comment).toHaveAttribute('aria-invalid', 'true')
  await comment.fill('Заказ выдали быстро. Спасибо!')
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  const saved = page.getByRole('region', { name: 'Ваш отзыв' })
  await expect(saved.getByText('5 из 5')).toBeVisible()
  await expect(saved.getByText('Заказ выдали быстро. Спасибо!')).toBeVisible()
  await page.reload()
  await expect(saved.getByText('Заказ выдали быстро. Спасибо!')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Отправить отзыв' })).toHaveCount(0)
  await page.getByRole('link', { name: 'Все заказы' }).click()
  await page.getByRole('button', { name: 'Показать ещё', exact: true }).click()
  await expect(page.getByRole('link', { name: 'Посмотреть отзыв о заказе №105, оценка 5 из 5' })).toBeVisible()
})

test('an older completed order can be added to the cart from history and repeated from its details', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105), completedOrder(103)]
  await installBackend(page, backend)
  let detailReads = 0
  let detailsUnavailable = true
  await page.route('**/api/v1/orders/103', route => {
    detailReads++
    if (detailsUnavailable) return route.fulfill({ status: 503, json: { code: 'INTERNAL_ERROR', status: 503 } })
    return route.fallback()
  })

  await page.goto('/orders')
  await login(page)
  await page.setViewportSize({ width: 320, height: 800 })
  const addFromHistory = page.getByRole('button', { name: 'Добавить в корзину заказ №103', exact: true })
  await expect(addFromHistory).toBeEnabled()
  expect(detailReads).toBe(0)
  await addFromHistory.click()
  await expect(page.getByText(/Не удалось загрузить состав заказа/)).toBeVisible()
  expect(backend.state.carts[7]).toBeUndefined()

  detailsUnavailable = false
  await addFromHistory.click()
  await expect(page.getByText('Добавлено позиций: 1.', { exact: true })).toBeVisible()
  expect(detailReads).toBe(2)
  expect(backend.state.carts[7]?.items[0]?.quantity).toBe(1)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)

  await page.getByRole('link', { name: 'Открыть заказ №103', exact: true }).click()
  const repeatOrder = page.getByRole('button', { name: 'Повторить заказ №103', exact: true })
  await expect(repeatOrder).toHaveClass(/button--primary/)
  await expect(page.getByRole('link', { name: 'Выбрать еду', exact: true })).toHaveCount(0)
  await repeatOrder.click()
  await expect(page.getByText('Добавлено позиций: 1.', { exact: true })).toBeVisible()
  expect(backend.state.carts[7]?.items[0]?.quantity).toBe(2)
})

test('a lost review response is recovered from the server without repeating the write', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105)]
  await installBackend(page, backend)
  let attempts = 0
  await page.route('**/api/v1/orders/105/review', async route => {
    attempts++
    const request = route.request()
    const response = await backend.handle(new Request(request.url(), { method: request.method(), headers: request.headers(), body: request.postData() }))
    expect(response.status).toBe(201)
    await route.abort('connectionreset')
  })
  await page.goto('/orders/105#review')
  await login(page)
  await expect(page).toHaveURL('/orders/105#review')
  await page.getByRole('radio', { name: '4 из 5' }).press('Space')
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  await expect(page.getByRole('region', { name: 'Ваш отзыв' }).getByText('4 из 5')).toBeVisible()
  expect(attempts).toBe(1)
  expect(backend.state.orders[7]?.[0]?.review).toMatchObject({ rating: 4, comment: null })
})

test('reviews of a place require login and load the next page after a read failure', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[8] = Array.from({ length: 21 }, (_, index) => ({
    ...completedOrder(130 - index),
    review: {
      rating: index === 0 ? 3 : 5,
      comment: index === 0 ? null : `Отзыв покупателя ${index}`,
      created_at: new Date(Date.UTC(2026, 10, 18, 12, 30 - index)).toISOString(),
    },
  }))
  await installBackend(page, backend)
  const cursors: (string | null)[] = []
  let nextPageUnavailable = true
  await page.route(/\/api\/v1\/places\/1\/reviews(?:\?|$)/, route => {
    expect(route.request().headers().authorization).toMatch(/^Bearer /)
    const cursor = new URL(route.request().url()).searchParams.get('cursor')
    cursors.push(cursor)
    if (cursor && nextPageUnavailable) return route.fulfill({ status: 503, json: { code: 'INTERNAL_ERROR', status: 503 } })
    return route.fallback()
  })

  await page.goto('/places/1?category=DRINKS')
  await page.getByRole('link', { name: 'Отзывы', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Войдите, чтобы посмотреть отзывы' })).toBeVisible()
  expect(cursors).toEqual([])
  await login(page)
  await expect(page).toHaveURL('/places/1/reviews?category=DRINKS')
  await page.setViewportSize({ width: 320, height: 800 })
  await expect(page.getByRole('heading', { name: 'Отзывы о точке' })).toBeVisible()
  await expect(page.getByText('3 из 5', { exact: true })).toBeVisible()
  await expect(page.getByText('Отзыв покупателя 20', { exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: 'Показать ещё', exact: true }).click()
  await expect(page.getByText('Отзыв покупателя 1', { exact: true })).toBeVisible()
  const retry = page.getByRole('button', { name: 'Повторить загрузку', exact: true })
  await expect(retry).toBeVisible()
  nextPageUnavailable = false
  await retry.click()
  await expect(page.getByText('Отзыв покупателя 20', { exact: true })).toBeVisible()
  expect(cursors[0]).toBeNull()
  expect(new Set(cursors.slice(1)).size).toBe(1)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await page.getByRole('link', { name: 'К меню', exact: true }).click()
  await expect(page).toHaveURL('/places/1?category=DRINKS')

  await page.goto('/places/2/reviews')
  await expect(page.getByRole('heading', { name: 'У этой точки пока нет отзывов' })).toBeVisible()
  await page.goto('/places/999/reviews')
  await expect(page.getByRole('heading', { name: 'Точка не найдена' })).toBeVisible()
})

test('a saved order review refreshes the cached reviews of its place', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105)]
  await installBackend(page, backend)
  await page.goto('/places/1/reviews')
  await login(page)
  await expect(page.getByRole('heading', { name: 'У этой точки пока нет отзывов' })).toBeVisible()
  await page.getByRole('link', { name: 'Заказы', exact: true }).click()
  await page.getByRole('link', { name: 'Оставить отзыв о заказе №105', exact: true }).click()
  await page.getByRole('radio', { name: '5 из 5' }).check()
  await page.getByRole('textbox', { name: /Комментарий/ }).fill('Сытно и свежо')
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  await expect(page.getByRole('heading', { name: 'Ваш отзыв' })).toBeVisible()
  await page.getByRole('link', { name: 'Все отзывы о точке', exact: true }).click()
  await expect(page).toHaveURL('/places/1/reviews')
  await expect(page.getByText('Сытно и свежо', { exact: true })).toBeVisible()
})

test('saved places keep their server order and can be removed with the keyboard', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.places[1]!.status = 'CLOSED'
  await installBackend(page, backend)
  await page.goto('/places/2?category=DRINKS')
  await page.getByRole('link', { name: 'Войти, чтобы сохранить «Шаурма у Парка»' }).click()
  await expect(page.getByRole('heading', { name: 'Войдите для доступа к избранному' })).toBeVisible()
  await login(page)
  await expect(page).toHaveURL('/places/2?category=DRINKS')
  expect(backend.state.favorites[7]).toBeUndefined()
  const park = page.getByRole('button', { name: 'Избранное для точки «Шаурма у Парка»' })
  const university = page.getByRole('button', { name: 'Избранное для точки «Шаурма у Вуза»' })
  await park.click()
  await expect(park).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('link', { name: 'Все точки', exact: true }).click()
  await university.click()
  await expect(university).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await page.setViewportSize({ width: 320, height: 800 })
  await page.reload()
  await expect(page.getByRole('heading', { level: 2 })).toHaveText(['Шаурма у Вуза', 'Шаурма у Парка'])
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await expect(page.getByRole('article').nth(1).getByText('Закрыто')).toBeVisible()
  await expect(park).toHaveAttribute('aria-pressed', 'true')
  await university.press('Enter')
  await expect(university).toHaveCount(0)
  await expect(park).toBeFocused()
  await park.press('Enter')
  await expect(page.getByRole('heading', { name: 'В избранном пока пусто' })).toBeVisible()
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused()
})

test('favorites recover after failed responses and stay private when changing accounts', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  let readsFail = true
  await page.route('**/api/v1/favorites', route => readsFail
    ? route.fulfill({ status: 503, json: { code: 'INTERNAL_ERROR', status: 503, message: 'Unavailable' } })
    : route.fallback())
  let additions = 0
  await page.route('**/api/v1/favorites/1', async route => {
    const request = route.request()
    if (request.method() !== 'PUT') return route.fallback()
    additions += 1
    if (additions > 1) {
      const response = await backend.handle(new Request(request.url(), { method: 'PUT', headers: request.headers() }))
      expect(response.status).toBe(204)
    }
    await route.abort('connectionreset')
  })

  await page.goto('/favorites')
  await page.getByRole('link', { name: 'Вернуться к выбору' }).click()
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await login(page)
  await expect(page.getByRole('heading', { name: 'Не удалось загрузить избранное' })).toBeVisible()
  readsFail = false
  await page.getByRole('button', { name: 'Попробовать ещё раз' }).click()
  await page.getByRole('link', { name: 'Выбрать точку', exact: true }).click()
  const university = page.getByRole('button', { name: 'Избранное для точки «Шаурма у Вуза»' })
  await university.click()
  const unconfirmed = page.getByRole('alert').filter({ hasText: 'Не удалось подтвердить изменение избранного' })
  await expect(unconfirmed).toBeVisible()
  await expect(university).toHaveAttribute('aria-pressed', 'false')
  expect(additions).toBe(1)
  await university.click()
  await expect(university).toHaveAttribute('aria-pressed', 'true')
  await expect(unconfirmed).toHaveCount(0)
  expect(additions).toBe(2)
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Шаурма у Вуза' })).toBeVisible()

  await page.getByLabel('Меню аккаунта').click()
  await page.getByRole('button', { name: 'Выйти' }).click()
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await page.getByRole('link', { name: 'Создать аккаунт' }).click()
  await page.getByLabel('Имя', { exact: true }).fill('Мария')
  await page.getByLabel('Телефон', { exact: true }).fill('+79000000002')
  await page.getByLabel('Пароль', { exact: true }).fill(demoPassword)
  await page.getByRole('button', { name: 'Создать аккаунт' }).click()
  await expect(page.getByRole('heading', { name: 'В избранном пока пусто' })).toBeVisible()
  expect(backend.state.favorites[7]).toEqual([1])
})

for (const status of [404, 500]) {
  test(`committed order with POST ${status} remains unknown after reload`, async ({ page }) => {
    const backend = new FixtureBackend(); backend.postCommitStatus = status; await installBackend(page, backend)
    await addClassic(page)
    await page.getByRole('button', { name: /Заказать ·/ }).click()
    await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
    expect(backend.state.orders[7]).toHaveLength(1)
    await page.reload()
    await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
    await page.getByRole('button', { name: 'Проверить', exact: true }).click()
    await expect(page.getByRole('link', { name: 'Заказ №105', exact: true })).toBeVisible()
    await expect(page.getByRole('button', { name: /Заказать ·/ })).toHaveCount(0)
    expect(backend.createCount).toBe(1)
  })
}

test('changed dishes at the same amount require fresh confirmation', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  backend.menus.get(1)!.find(item => item.id === 13)!.base_price = 270
  backend.state.carts[7]!.items[0]!.menu_item_id = 13
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('alert').filter({ hasText: 'Состав или цены обновились' })).toBeVisible()
  expect(backend.createCount).toBe(0)
  await expect(page.getByRole('heading', { name: 'Шаурма сырная' })).toBeVisible()
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page).toHaveURL('/orders/105')
  expect(backend.createCount).toBe(1)
})

test('storage write failure prevents checkout without losing the cart', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.evaluate(() => {
    const original = Storage.prototype.setItem
    Storage.prototype.setItem = function (key, value) { if (key.endsWith(':checkout')) throw new DOMException('Blocked', 'QuotaExceededError'); return original.call(this, key, value) }
  })
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('alert').filter({ hasText: 'Не удалось сохранить состояние оформления' })).toBeVisible()
  expect(backend.createCount).toBe(0)
  await expect(page.getByRole('button', { name: /Удалить Шаурма классическая/ })).toBeEnabled()
})

test('different point replacement requires a dialog and preserves cancellation', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.goto('/places/2/items/112')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  const dialog = page.getByRole('dialog', { name: 'Начать корзину в другой точке?' })
  await expect(dialog).toBeVisible()
  await expect(dialog.getByRole('button', { name: 'Оставить корзину', exact: true })).toBeFocused()
  await page.keyboard.press('Escape')
  expect(backend.state.carts[7]!.place_id).toBe(1)
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await dialog.getByRole('button', { name: 'Заменить корзину' }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  expect(backend.state.carts[7]!.place_id).toBe(2)
})

test('unavailable cart has no partial or zero total and supports removal', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  backend.menus.get(1)!.find(item => item.id === 12)!.is_available = false
  await page.reload()
  await expect(page.getByText('Полная стоимость неизвестна. Исправьте недоступные позиции.')).toBeVisible()
  await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeDisabled()
  await page.getByRole('button', { name: 'Удалить Шаурма классическая' }).click()
  await expect(page.getByRole('heading', { name: 'Корзина пока пустая' })).toBeVisible()
})

test('direct missing order and mobile 320px content remain usable', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.goto('/orders/999')
  await expect(page.getByRole('heading', { name: 'Заказ не найден' })).toBeVisible()
  await page.setViewportSize({ width: 320, height: 700 })
  await page.goto('/places/1')
  await expect(page.getByRole('heading', { name: 'Шаурма у Вуза', exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.goto('/cart')
  await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
})

test('a private 401 returns to login with the same context', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.route('**/api/v1/orders/999', route => route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'AUTHENTICATION_FAILED', status: 401 }) }))
  await page.goto('/orders/999')
  await expect(page).toHaveURL(/\/login\?/)
  expect(new URL(page.url()).searchParams.get('returnTo')).toBe('/orders/999')
  await expect(page.getByRole('heading', { name: 'Войдите, чтобы продолжить заказ' })).toBeVisible()
})

test('an unreadable 404 is not treated as a missing order', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.route('**/api/v1/orders/999', route => route.fulfill({ status: 404, contentType: 'text/html', body: '<html>Bad gateway</html>' }))
  await page.goto('/orders/999')
  await expect(page.getByRole('heading', { name: 'Не удалось загрузить заказ' })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Заказ не найден' })).toHaveCount(0)
})

test('a failed lazy chunk allows safe reload with the checkout marker', async ({ page }) => {
  const backend = new FixtureBackend(); backend.postCommitStatus = 500; await installBackend(page, backend); await addClassic(page)
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
  await page.route('**/src/modules/orders/OrdersPage.vue', route => route.abort())
  await page.getByRole('link', { name: 'Заказы', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Обновить страницу', exact: true })).toBeVisible()
  await page.unroute('**/src/modules/orders/OrdersPage.vue')
  await page.getByRole('button', { name: 'Обновить страницу', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
  expect(backend.createCount).toBe(1)
})

test('keyboard deletion focuses an enabled neighbour and the empty-cart heading', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.goto('/places/1/items/16')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  await page.goto('/cart')
  await expect(page.getByRole('button', { name: /Уменьшить количество.*Чёрный чай/ })).toBeDisabled()
  await page.getByRole('button', { name: 'Удалить Шаурма классическая' }).focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('heading', { name: 'Шаурма классическая', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /Увеличить количество.*Чёрный чай/ })).toBeFocused()
  await page.getByRole('button', { name: 'Удалить Чёрный чай' }).focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('heading', { name: 'Корзина пока пустая', exact: true })).toBeFocused()
})

test('a lazy failure inside the desktop item dialog preserves choices and checkout recovery', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 })
  const backend = new FixtureBackend(); backend.postCommitStatus = 500; await installBackend(page, backend); await addClassic(page)
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
  await page.goto('/places/1/items/13')
  const dialog = page.getByRole('dialog', { name: 'Шаурма сырная', exact: true })
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('Халапеньо').check()
  await dialog.getByRole('button', { name: /Увеличить количество/ }).click()
  await page.route('**/src/modules/cart/CartPage.vue', route => route.abort())
  await dialog.getByRole('link', { name: 'Проверить корзину', exact: true }).click()
  await expect(dialog.getByRole('button', { name: 'Обновить страницу', exact: true })).toBeVisible()
  await page.unroute('**/src/modules/cart/CartPage.vue')
  await dialog.getByRole('button', { name: 'Обновить страницу', exact: true }).click()
  await expect(dialog).toBeVisible()
  await expect(dialog.getByLabel('Халапеньо')).toBeChecked()
  await expect(dialog.locator('.quantity-control__value')).toHaveText('2')
  await expect(dialog.getByRole('button', { name: /Добавить ·/ })).toBeDisabled()
  expect(backend.createCount).toBe(1)
})

test('an unsaved draft prevents reload from the desktop update action', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 })
  const backend = new FixtureBackend(); await installBackend(page, backend)
  await page.goto('/places/1/items/13')
  const dialog = page.getByRole('dialog', { name: 'Шаурма сырная', exact: true })
  await expect(dialog).toBeVisible()
  await page.evaluate(() => {
    const original = Storage.prototype.setItem
    Storage.prototype.setItem = function (key, value) { if (key.endsWith(':draft')) throw new DOMException('Blocked', 'QuotaExceededError'); return original.call(this, key, value) }
  })
  await dialog.getByLabel('Халапеньо').check()
  await dialog.getByRole('button', { name: /Увеличить количество/ }).click()
  await page.evaluate(() => window.dispatchEvent(new Event('vite:preloadError', { cancelable: true })))
  let navigations = 0
  page.on('framenavigated', frame => { if (frame === page.mainFrame()) navigations += 1 })
  await dialog.getByRole('button', { name: 'Обновить страницу', exact: true }).click()
  await expect(dialog.getByRole('alert').filter({ hasText: 'Не удалось сохранить выбранные опции' })).toBeVisible()
  await expect(dialog.getByLabel('Халапеньо')).toBeChecked()
  await expect(dialog.locator('.quantity-control__value')).toHaveText('2')
  expect(navigations).toBe(0)
})

test('session restores on reload via refresh, recovers a read from 401, and revokes on logout', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  let refreshCount = 0
  let logoutHeader: string | null = null
  let forceCart401Once = false
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path.endsWith('/auth/refresh')) refreshCount += 1
    if (path.endsWith('/auth/logout')) logoutHeader = request.headers()['x-auth-request'] ?? null
    if (forceCart401Once && path.endsWith('/cart')) {
      forceCart401Once = false
      return route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'AUTHENTICATION_FAILED', status: 401 }) })
    }
    return route.fallback()
  })

  await addClassic(page)
  refreshCount = 0
  await page.evaluate(() => sessionStorage.clear())
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Шаурма классическая' })).toBeVisible()
  expect(refreshCount).toBe(1)

  await page.getByRole('link', { name: 'Заказы', exact: true }).click()
  await expect(page).toHaveURL('/orders')
  forceCart401Once = true
  await page.goto('/cart')
  await expect(page.getByRole('heading', { name: 'Шаурма классическая' })).toBeVisible()
  expect(refreshCount).toBe(2)

  await page.getByLabel('Меню аккаунта').click()
  await page.getByRole('button', { name: 'Выйти' }).click()
  await expect(page).toHaveURL('/')
  expect(logoutHeader).toBe('1')
  await page.goto('/cart')
  await expect(page).toHaveURL(/\/login/)
})

test('expired refresh while adding an item keeps the draft across re-login and places show coordinates when set', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await page.goto('/')
  await expect(page.getByRole('link', { name: 'Открыть точку «Шаурма у Вуза» на карте' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Открыть точку «Шаурма у Парка» на карте' })).toHaveCount(0)

  await page.goto('/places/1/items/12')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await login(page)
  await expect(page).toHaveURL('/places/1/items/12')
  await page.getByLabel('Халапеньо').check()
  await page.getByRole('button', { name: /Увеличить количество/ }).click()

  backend.state.refreshSessions = []
  backend.state.activeRefreshToken = null
  await page.route('**/api/v1/cart', route => route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'AUTHENTICATION_FAILED', status: 401 }) }), { times: 1 })
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page).toHaveURL(/\/login\?/)
  expect(new URL(page.url()).searchParams.get('returnTo')).toBe('/places/1/items/12')
  await expect(page.getByText('Выбранное блюдо сохранено. После входа вы сможете проверить и добавить его.')).toBeVisible()

  await login(page)
  await expect(page).toHaveURL('/places/1/items/12')
  await expect(page.getByLabel('Халапеньо')).toBeChecked()
  await expect(page.locator('.quantity-control__value')).toHaveText('2')
})
