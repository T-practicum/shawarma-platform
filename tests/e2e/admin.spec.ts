import { expect, test } from '@playwright/test'
import { demoPlaces } from '../../src/mocks/fixtures'

test('admin can limit a global promo to one use per account', async ({ page }) => {
  await page.route('**/api/v1/**', (route) => {
    const request = route.request()
    if (new URL(request.url()).pathname.endsWith('/business/places')) {
      return route.fulfill({ json: demoPlaces })
    }
    if (request.method() === 'POST') {
      return route.fulfill({ status: 201, json: { code: 'STUDENT', promo_code_id: 17 } })
    }
    return route.fulfill({ json: { items: [], next_cursor: null } })
  })
  await page.goto('/admin?section=promos')
  await page.getByLabel('Пароль администратора').fill('demo-admin')
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
  const flag = page.getByRole('checkbox', { name: 'Один раз на аккаунт' })
  await expect(flag).not.toBeChecked()
  await page.getByLabel('Код промокода', { exact: true }).fill('STUDENT')
  await page.getByLabel('Лимит использований').selectOption('limited')
  await page.getByLabel('Максимум использований').fill('100')
  await flag.check()
  const submitted = page.waitForRequest((req) =>
    req.method() === 'POST' && req.url().endsWith('/admin/promo-codes'),
  )
  await page.getByRole('button', { name: 'Выпустить общий промокод' }).click()
  expect((await submitted).postDataJSON()).toMatchObject({
    code: 'STUDENT',
    max_uses: 100,
    once_per_user: true,
  })
  await expect(flag).not.toBeChecked()
})

test('admin sections require a verified password, including after reload', async ({ page }) => {
  let validPassword = 'demo-admin'
  let placeRequests = 0
  await page.route('**/api/v1/**', (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path.endsWith('/business/places')) {
      placeRequests++
      return route.fulfill({ json: demoPlaces })
    }
    if (
      path.endsWith('/admin/promo-codes') &&
      request.headers()['x-admin-password'] === validPassword
    ) {
      return route.fulfill({ json: { items: [], next_cursor: null } })
    }
    return route.fulfill({
      status: 401,
      json: { code: 'AUTHENTICATION_FAILED', message: 'Password rejected' },
    })
  })

  await page.goto('/admin?section=promos')
  const password = page.getByLabel('Пароль администратора')
  const login = page.getByRole('button', { name: 'Войти', exact: true })
  const nav = page.getByRole('navigation', { name: 'Разделы администрирования' })
  const promo = page.getByRole('heading', { name: 'Новый общий промокод' })
  await expect(password).toBeVisible({ timeout: 20_000 })
  await expect(nav).toHaveCount(0)
  await expect(promo).toHaveCount(0)

  await password.fill('wrong')
  await login.click()
  await expect(page.getByRole('alert')).toContainText('Неверный пароль')
  await expect(nav).toHaveCount(0)
  expect(placeRequests).toBe(0)

  await password.fill(validPassword)
  await login.click()
  await expect(nav).toBeVisible()
  await expect(promo).toBeVisible()
  await page.getByRole('button', { name: 'Закрыть доступ' }).click()
  await expect(password).toBeFocused()
  await expect(nav).toHaveCount(0)

  await password.fill(validPassword)
  await login.click()
  await expect(promo).toBeVisible()
  validPassword = 'new-password'
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('Неверный пароль')
  await expect(promo).toHaveCount(0)
})
