import { createHash } from 'node:crypto'
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

export const root = fileURLToPath(new URL('../', import.meta.url))
export const contracts = path.join(root, 'contracts')
export const schemaNames = ['backend_api.yaml', 'client_api.yaml', '_common.yaml']
export const sha256 = (bytes) => createHash('sha256').update(bytes).digest('hex')

export async function readJson(filename) {
  return JSON.parse(await readFile(filename, 'utf8'))
}

function assertEqual(actual, expected, description) {
  if (actual !== expected) {
    throw new Error(`${description}: expected ${expected}, received ${actual}`)
  }
}

export async function verifySnapshot(directory = contracts) {
  const lock = await readJson(path.join(directory, 'source-lock.json'))
  assertEqual(lock.schemaVersion, 1, 'Source lock version')
  if (!/^[a-f0-9]{40}$/.test(lock.commit)) throw new Error('Invalid source commit SHA.')
  assertEqual(lock.files.length, schemaNames.length, 'Source file count')
  const sources = new Map()
  for (const name of schemaNames) {
    const relativePath = `upstream/${name}`
    const entries = lock.files.filter((entry) => entry.path === relativePath)
    assertEqual(entries.length, 1, `${relativePath} lock entries`)
    const entry = entries[0]
    const bytes = await readFile(path.join(directory, relativePath))
    assertEqual(bytes.length, entry.bytes, `${relativePath} byte length`)
    assertEqual(sha256(bytes), entry.sha256, `${relativePath} SHA-256`)
    sources.set(name, bytes)
  }
  return { lock, sources }
}

// Only this disposable copy is normalized and patched. Upstream stays byte-exact.
export async function withPreparedContract(callback) {
  const { lock, sources } = await verifySnapshot()
  const patchLock = await readJson(path.join(contracts, 'patches/lock.json'))
  assertEqual(patchLock.schemaVersion, 1, 'Patch lock version')
  assertEqual(patchLock.sourceCommit, lock.commit, 'Patch source commit')
  for (const entry of patchLock.patches) {
    if (!/^[a-z0-9-]+\.json$/.test(entry.path)) throw new Error('Invalid patch filename.')
    const bytes = await readFile(path.join(contracts, 'patches', entry.path))
    assertEqual(sha256(bytes), entry.sha256, `${entry.path} SHA-256`)
    const patch = JSON.parse(bytes.toString('utf8'))
    if (!schemaNames.includes(patch.file)) throw new Error('Patch targets an unknown schema.')
    if (typeof patch.before !== 'string' || !patch.before || typeof patch.after !== 'string') {
      throw new Error(`Invalid exact replacement in ${entry.path}.`)
    }
    const source = sources.get(patch.file).toString('utf8').replace(/\r\n/g, '\n')
    assertEqual(source.split(patch.before).length - 1, 1, `${entry.path} matching locations`)
    sources.set(patch.file, Buffer.from(source.replace(patch.before, patch.after)))
  }
  const temporary = await mkdtemp(path.join(tmpdir(), 'shawarma-contract-'))
  try {
    for (const [name, bytes] of sources) await writeFile(path.join(temporary, name), bytes)
    return await callback(temporary, lock)
  } finally {
    await rm(temporary, { recursive: true, force: true })
  }
}
