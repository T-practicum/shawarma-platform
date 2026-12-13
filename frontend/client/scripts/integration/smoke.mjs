import assert from 'node:assert/strict';
import { randomInt } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const base = new URL(process.env.CLIENT_INTEGRATION_URL ?? 'http://127.0.0.1:18080/api/v1');
const withKitchen = process.argv.includes('--kitchen');
const report = { startedAt: new Date().toISOString(), origin: base.origin, kitchen: withKitchen, steps: [], passed: false };

function composeCommand() {
  const explicit = process.env.CLIENT_INTEGRATION_COMPOSE_BIN;
  if (explicit) {
    assert.ok(existsSync(explicit), 'CLIENT_INTEGRATION_COMPOSE_BIN must point to an existing executable.');
    return { executable: explicit, prefix: [] };
  }
  const desktop = 'C:\\Program Files\\Docker\\Docker\\resources\\cli-plugins\\docker-compose.exe';
  if (process.platform === 'win32' && existsSync(desktop)) return { executable: desktop, prefix: [] };
  return { executable: 'docker', prefix: ['compose'] };
}

function isolatedStandGuard() {
  assert.equal(base.protocol, 'http:', 'Integration smoke accepts the isolated HTTP stand only.');
  assert.equal(base.hostname, '127.0.0.1', 'External/shared API addresses are forbidden.');
  assert.equal(base.port, '18080', 'Integration smoke is limited to port 18080.');
  assert.equal(base.pathname, '/api/v1', 'Expected /api/v1 exactly once.');
  assert.equal(base.search + base.hash, '', 'Query/hash are forbidden in the base URL.');
  const envPath = path.join(root, '.env.integration.local');
  assert.ok(existsSync(envPath), 'Initialize the isolated compose environment first.');
  const compose = composeCommand();
  const raw = execFileSync(compose.executable, [
    ...compose.prefix, '--project-name', 'shawarma-client-integration', '--env-file', envPath,
    '-f', path.join(root, 'compose.integration.yml'), 'ps', '--format', 'json',
  ], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
  const containers = raw.startsWith('[') ? JSON.parse(raw) : raw.split(/\r?\n/).filter(Boolean).map((line) => JSON.parse(line));
  const app = containers.find((container) => container.Service === 'app' && container.State === 'running');
  assert.ok(app, 'The app must belong to the running shawarma-client-integration compose project.');
  assert.ok(app.Publishers?.some((publisher) => publisher.TargetPort === 8080 && publisher.PublishedPort === 18080 && publisher.URL === '127.0.0.1'),
    'The isolated app must publish 127.0.0.1:18080.');
}

async function request(method, route, { token, cookie, headers: extraHeaders, body, statuses = [200], name = route } = {}) {
  let response;
  try {
    response = await fetch(base.origin + base.pathname + route, {
      method, signal: AbortSignal.timeout(15000),
      headers: {
        Accept: 'application/json',
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(cookie ? { Cookie: cookie } : {}),
        ...extraHeaders,
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  } catch {
    throw new Error(method === 'POST' && route === '/orders'
      ? 'UNKNOWN_CHECKOUT: request was dispatched; do not retry this order automatically.'
      : `Network failure during ${name}.`);
  }
  report.steps.push({ name, method, status: response.status });
  assert.ok(statuses.includes(response.status), `${name}: unexpected HTTP ${response.status}; mutations are never retried.`);
  const setCookie = response.headers.get('set-cookie');
  const nextCookie = setCookie ? setCookie.split(';')[0] : null;
  if (response.status === 204) return { data: null, cookie: nextCookie };
  assert.match(response.headers.get('content-type') ?? '', /application\/json/i, `${name}: expected JSON.`);
  return { data: await response.json(), cookie: nextCookie };
}

function assertCart(cart) {
  assert.ok(Array.isArray(cart.items));
  assert.ok(cart.total_amount === null || typeof cart.total_amount === 'number');
  for (const item of cart.items) {
    assert.ok(Number.isSafeInteger(item.item_id));
    assert.ok(Number.isSafeInteger(item.quantity) && item.quantity > 0);
  }
  return cart;
}

function assertOrder(order) {
  assert.ok(Number.isSafeInteger(order.order_id) && order.order_id > 0);
  assert.ok(['ACCEPTED', 'COOKING', 'READY', 'COMPLETED', 'CANCELLED'].includes(order.status));
  assert.equal(order.order_type, 'PICKUP');
  assert.ok(order.total_amount > 0);
  assert.ok(Array.isArray(order.items) && order.items.length > 0);
  return order;
}

async function main() {
  isolatedStandGuard();
  const health = await fetch(base.origin + '/actuator/health/readiness', { signal: AbortSignal.timeout(5000) });
  assert.equal(health.status, 200, 'Isolated backend is not ready.');
  const { data: places } = await request('GET', '/business/places', { name: 'public places' });
  assert.ok(Array.isArray(places) && places.length > 0);
  const place = places.find((candidate) => candidate.status === 'OPEN' && (!withKitchen || [1, 2].includes(candidate.id)));
  assert.ok(place, 'No OPEN test place. Dev fixtures use real hours; controlled backend Clock is still required for time-independent E2E.');
  assert.ok(place.coordinates === null || (typeof place.coordinates?.latitude === 'number' && typeof place.coordinates?.longitude === 'number'));
  await request('GET', `/business/places/${place.id}`, { name: 'public place details' });
  const { data: menu } = await request('GET', `/places/${place.id}/menu`, { name: 'public menu' });
  const dish = menu.find((candidate) => candidate.is_available);
  assert.ok(dish, 'No available dish in the isolated fixture.');
  const selected = ['ADDON', 'EXCLUSION'].flatMap((type) => {
    const option = dish.modifiers?.find((candidate) => candidate.type === type && candidate.is_available);
    return option ? [{ modifier_id: option.id }] : [];
  });
  const phone = '+7' + String(randomInt(1_000_000_000, 9_999_999_999));
  const password = 'Integration-Only-123';
  const { data: customer } = await request('POST', '/auth/register', {
    body: { name: 'Проверка клиента', phone, password }, statuses: [201], name: 'unique customer registration',
  });
  assert.ok(Number.isSafeInteger(customer.user_id));
  const loginRes = await request('POST', '/auth/login', { body: { phone, password }, name: 'customer login' });
  assert.equal(loginRes.data.token_type, 'Bearer');
  assert.ok(typeof loginRes.data.access_token === 'string' && loginRes.data.access_token.length > 0);
  assert.ok(loginRes.cookie, 'Login must set customer refresh cookie.');
  await request('POST', '/auth/refresh', { cookie: loginRes.cookie, statuses: [403], name: 'refresh requires X-Auth-Request' });
  const refreshed = await request('POST', '/auth/refresh', { cookie: loginRes.cookie, headers: { 'X-Auth-Request': '1' }, name: 'customer session refresh' });
  assert.ok(refreshed.data.access_token && refreshed.cookie);
  let activeCookie = refreshed.cookie;
  const token = refreshed.data.access_token;
  assert.equal(assertCart((await request('GET', '/cart', { token, name: 'fresh cart' })).data).items.length, 0);
  assert.equal((await request('GET', '/orders/latest', { token, statuses: [204], name: 'latest without orders' })).data, null);
  assert.deepEqual((await request('GET', '/orders/active', { token, name: 'active without orders' })).data, []);
  const addBody = { menu_item_id: dish.id, quantity: 1, selected_modifiers: selected };
  let cart = assertCart((await request('POST', '/cart/items', { token, body: addBody, statuses: [200, 201], name: 'add configured dish' })).data);
  const itemId = cart.items[0].item_id;
  cart = assertCart((await request('PATCH', `/cart/items/${itemId}`, { token, body: { quantity: 2 }, name: 'update quantity' })).data);
  assert.equal(cart.items[0].quantity, 2);
  await request('DELETE', `/cart/items/${itemId}`, { token, statuses: [200], name: 'remove position' });
  assert.equal(assertCart((await request('GET', '/cart', { token })).data).items.length, 0);
  await request('POST', '/cart/items', { token, body: addBody, statuses: [200, 201], name: 'add before clear' });
  await request('DELETE', '/cart', { token, statuses: [204], name: 'clear cart' });
  assert.equal(assertCart((await request('GET', '/cart', { token })).data).items.length, 0);
  cart = assertCart((await request('POST', '/cart/items', { token, body: addBody, statuses: [200, 201], name: 'final add' })).data);
  const { data: order } = await request('POST', '/orders', { token, body: {}, statuses: [201], name: 'pickup order creation' });
  assert.equal(Math.round(order.total_amount * 100), Math.round(cart.total_amount * 100));
  assert.equal(order.place_id, place.id);
  report.orderId = order.order_id;
  assert.equal(assertCart((await request('GET', '/cart', { token, name: 'cart after order' })).data).items.length, 0);
  assert.equal(assertOrder((await request('GET', `/orders/${order.order_id}`, { token, name: 'order by ID' })).data).order_id, order.order_id);
  assert.ok((await request('GET', '/orders/active', { token })).data.some((candidate) => candidate.order_id === order.order_id));
  assert.equal(assertOrder((await request('GET', '/orders/latest', { token })).data).order_id, order.order_id);
  if (withKitchen) {
    const { data: staffLogin } = await request('POST', '/business/auth/login', {
      body: { username: place.id === 1 ? 'dev_vuz_cook' : 'dev_hub_cook', password: 'shawarma-dev' }, name: 'isolated dev kitchen login',
    });
    for (const status of ['COOKING', 'READY', 'COMPLETED']) {
      await request('PATCH', `/kitchen/orders/${order.order_id}/status`, { token: staffLogin.access_token, body: { status }, name: `kitchen ${status}` });
      const actual = assertOrder((await request('GET', `/orders/${order.order_id}`, { token, name: `customer observes ${status}` })).data);
      assert.equal(actual.status, status);
      assert.ok(actual[status === 'COOKING' ? 'cooking_started_at' : status === 'READY' ? 'ready_at' : 'completed_at']);
    }
    assert.ok(!(await request('GET', '/orders/active', { token })).data.some((candidate) => candidate.order_id === order.order_id));
    assert.equal((await request('GET', '/orders/latest', { token })).data.status, 'COMPLETED');
  }
  await request('POST', '/auth/logout', { cookie: activeCookie, headers: { 'X-Auth-Request': '1' }, statuses: [204], name: 'customer logout' });
  await request('POST', '/auth/refresh', { cookie: activeCookie, headers: { 'X-Auth-Request': '1' }, statuses: [401], name: 'refresh rejected after logout' });
  report.passed = true;
}

try {
  await main();
} catch (error) {
  report.error = error instanceof Error ? error.message : 'Integration smoke failed.';
  process.exitCode = 1;
} finally {
  report.finishedAt = new Date().toISOString();
  const artifacts = path.join(root, 'artifacts');
  mkdirSync(artifacts, { recursive: true });
  writeFileSync(path.join(artifacts, 'integration-smoke.json'), JSON.stringify(report, null, 2) + '\n');
  console.log(JSON.stringify(report, null, 2));
}
