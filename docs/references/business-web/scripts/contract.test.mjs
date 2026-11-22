import assert from 'node:assert/strict'
import { cp, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { contracts, sha256, verifySnapshot, withPreparedContract } from './contract-lib.mjs'

test('the nullable correction affects only the disposable copy', async () => {
  const original = await readFile(path.join(contracts, 'upstream/backend_api.yaml'))
  let workingDirectory
  await withPreparedContract(async (temporary) => {
    workingDirectory = temporary
    const corrected = await readFile(path.join(temporary, 'backend_api.yaml'), 'utf8')
    const expected = original
      .toString('utf8')
      .replace(/\r\n/g, '\n')
      .replace(
        '        cancellation_reason:\n          nullable: true\n',
        '        cancellation_reason:\n',
      )
    assert.equal(corrected, expected)
    assert.match(corrected, /type: string\n\s+nullable: true\n\s+enum: \[null\]/)
  })
  assert.equal(
    sha256(await readFile(path.join(contracts, 'upstream/backend_api.yaml'))),
    sha256(original),
  )
  await assert.rejects(readFile(path.join(workingDirectory, 'backend_api.yaml')), {
    code: 'ENOENT',
  })
})

test('a byte change in the upstream snapshot is rejected', async () => {
  const temporary = await mkdtemp(path.join(tmpdir(), 'shawarma-contract-test-'))
  try {
    await cp(path.join(contracts, 'upstream'), path.join(temporary, 'upstream'), {
      recursive: true,
    })
    await cp(path.join(contracts, 'source-lock.json'), path.join(temporary, 'source-lock.json'))
    const target = path.join(temporary, 'upstream/backend_api.yaml')
    const bytes = await readFile(target)
    bytes[0] ^= 1
    await writeFile(target, bytes)
    await assert.rejects(verifySnapshot(temporary), /SHA-256/)
  } finally {
    await rm(temporary, { recursive: true, force: true })
  }
})
