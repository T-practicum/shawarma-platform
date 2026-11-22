import assert from 'node:assert/strict';
import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const origin = new URL(process.env.CLIENT_PREVIEW_URL ?? 'http://127.0.0.1:18081');
const report = { startedAt: new Date().toISOString(), origin: origin.origin, checks: [], passed: false };

async function read(route, headers = {}) {
  const response = await fetch(origin.origin + route, {
    method: 'GET', headers, signal: AbortSignal.timeout(15000), redirect: 'manual',
  });
  const body = await response.text();
  report.checks.push({ route, status: response.status, contentType: response.headers.get('content-type'), cacheControl: response.headers.get('cache-control'), encoding: response.headers.get('content-encoding') });
  return { response, body };
}

async function main() {
  assert.equal(origin.protocol, 'http:', 'Only the local HTTP preview is accepted.');
  assert.equal(origin.hostname, '127.0.0.1', 'External preview addresses are forbidden.');
  assert.equal(origin.port, '18081', 'Preview verification is limited to port 18081.');
  assert.equal(origin.pathname + origin.search + origin.hash, '/', 'Use the preview origin without a path/query/hash.');
  let index;
  for (const route of ['/', '/index.html', '/places/1', '/cart', '/orders/3']) {
    const result = await read(route);
    assert.equal(result.response.status, 200, `${route}: SPA route must return HTTP 200.`);
    assert.match(result.response.headers.get('content-type') ?? '', /text\/html/i, `${route}: expected HTML.`);
    assert.match(result.response.headers.get('cache-control') ?? '', /(?:^|,)\s*no-cache(?:\s|,|$)/i, `${route}: index must be revalidated.`);
    assert.match(result.body, /<div\s+id="app"/i, `${route}: expected application document.`);
    if (route === '/') index = result.body;
  }
  const js = index.match(/<script\b[^>]*\bsrc="(\/assets\/[^"<>]+\.js)"/i)?.[1];
  const css = index.match(/<link\b[^>]*\bhref="(\/assets\/[^"<>]+\.css)"/i)?.[1];
  assert.ok(js && css, 'Production document must reference bundled JS and CSS.');
  for (const asset of [js, css]) {
    assert.match(asset, /^\/assets\/[^/]+-[A-Za-z0-9_-]+\.(?:js|css)$/, 'Expected hashed Vite asset.');
    const result = await read(asset, { 'Accept-Encoding': 'gzip' });
    assert.equal(result.response.status, 200, `${asset}: asset must load.`);
    const cacheControl = result.response.headers.get('cache-control') ?? '';
    assert.match(cacheControl, /public/i);
    assert.match(cacheControl, /max-age=31536000/i);
    assert.match(cacheControl, /immutable/i);
    assert.ok(!/<div\s+id="app"/i.test(result.body), `${asset}: must not return SPA HTML.`);
    if (asset === js) {
      assert.match(result.response.headers.get('content-type') ?? '', /(?:application|text)\/javascript/i);
      assert.equal(result.response.headers.get('content-encoding'), 'gzip', 'Main JS must be gzip-compressed when requested.');
    } else assert.match(result.response.headers.get('content-type') ?? '', /text\/css/i);
  }
  for (const asset of ['/assets/non-existing-bundle.js', '/assets/non-existing-style.css', '/non-existing.js']) {
    const result = await read(asset);
    assert.equal(result.response.status, 404, `${asset}: absent asset must return HTTP 404.`);
    assert.ok(!/<div\s+id="app"/i.test(result.body), `${asset}: must not return application HTML.`);
  }
  const api = await read('/api/v1/non-existing', { Accept: 'application/json' });
  assert.ok([400, 401, 403, 404, 405].includes(api.response.status), 'Backend failure status must survive the proxy.');
  assert.match(api.response.headers.get('content-type') ?? '', /application\/json/i, 'API failure must remain JSON.');
  assert.ok(!/<div\s+id="app"/i.test(api.body), 'API failure must not become SPA HTML.');
  const error = JSON.parse(api.body);
  assert.equal(error.status, api.response.status, 'JSON error status must match HTTP status.');
  assert.ok(typeof error.code === 'string' && error.code.length > 0, 'Expected backend error code.');
  report.passed = true;
}

try {
  await main();
} catch (error) {
  report.error = error instanceof Error ? error.message : 'Preview verification failed.';
  process.exitCode = 1;
} finally {
  report.finishedAt = new Date().toISOString();
  const artifacts = path.join(root, 'artifacts');
  mkdirSync(artifacts, { recursive: true });
  writeFileSync(path.join(artifacts, 'preview-verification.json'), JSON.stringify(report, null, 2) + '\n');
  console.log(JSON.stringify(report, null, 2));
}
