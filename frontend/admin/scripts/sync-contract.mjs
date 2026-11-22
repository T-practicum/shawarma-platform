import { execFileSync } from 'node:child_process'
import { mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { parseArgs } from 'node:util'
import { contracts, readJson, schemaNames, sha256, verifySnapshot } from './contract-lib.mjs'

const usage =
  'Usage: npm run api:sync -- --repository ../shawarma-platform --commit <full 40-character SHA>'

async function main() {
  const { values } = parseArgs({
    options: {
      repository: { type: 'string' },
      commit: { type: 'string' },
      help: { type: 'boolean' },
    },
  })
  if (values.help) {
    console.log(usage)
    return
  }
  if (!values.repository || !/^[a-f0-9]{40}$/.test(values.commit ?? '')) throw new Error(usage)

  // Import only immutable Git blobs, never files from the backend working tree.
  const repository = await realpath(path.resolve(values.repository))
  const git = (...args) =>
    execFileSync(
      'git',
      ['-c', `safe.directory=${repository.replaceAll('\\', '/')}`, '-C', repository, ...args],
      { encoding: 'buffer', maxBuffer: 8 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] },
    )
  const commit = git('rev-parse', '--verify', `${values.commit}^{commit}`).toString('utf8').trim()
  if (commit !== values.commit)
    throw new Error('The requested SHA does not resolve to that exact commit.')
  const remote = git('remote', 'get-url', 'origin')
    .toString('utf8')
    .trim()
    .replace(/\.git$/, '')
  if (
    ![
      'https://github.com/T-practicum/shawarma-platform',
      'git@github.com:T-practicum/shawarma-platform',
    ].includes(remote)
  ) {
    throw new Error('The repository origin does not match T-practicum/shawarma-platform.')
  }
  const previous = await verifySnapshot()
  const sourceDirectory = 'docs/api'
  const sources = new Map(
    schemaNames.map((name) => [name, git('show', `${commit}:${sourceDirectory}/${name}`)]),
  )
  const lock = {
    schemaVersion: 1,
    repository: 'https://github.com/T-practicum/shawarma-platform',
    commit,
    importedOn: new Date().toISOString().slice(0, 10),
    sourceDirectory,
    files: [...sources].map(([name, bytes]) => ({
      path: `upstream/${name}`,
      sourcePath: `${sourceDirectory}/${name}`,
      bytes: bytes.length,
      sha256: sha256(bytes),
    })),
  }

  const temporary = await mkdtemp(path.join(tmpdir(), 'shawarma-contract-sync-'))
  try {
    for (const [name, bytes] of sources) await writeFile(path.join(temporary, name), bytes)
    // Resolve every reference and generate both roots before replacing the snapshot.
    const { default: openapiTS } = await import('openapi-typescript')
    for (const name of ['backend_api.yaml', 'client_api.yaml']) {
      await openapiTS(pathToFileURL(path.join(temporary, name)), { defaultNonNullable: false })
    }

    const lockPath = path.join(contracts, 'source-lock.json')
    const oldLock = await readFile(lockPath)
    try {
      for (const [name, bytes] of sources)
        await writeFile(path.join(contracts, 'upstream', name), bytes)
      await writeFile(lockPath, JSON.stringify(lock, null, 2) + '\n')
      await verifySnapshot()
    } catch (error) {
      for (const [name, bytes] of previous.sources)
        await writeFile(path.join(contracts, 'upstream', name), bytes)
      await writeFile(lockPath, oldLock)
      throw error
    }
    const patchLock = await readJson(path.join(contracts, 'patches/lock.json'))
    console.log(`Imported all three byte-exact schemas from ${commit}.`)
    if (patchLock.sourceCommit !== commit) {
      console.log(
        'Review contracts/patches/lock.json for the new commit before linting or generating.',
      )
    }
    console.log('Next: npm run api:lint, npm run api:generate, and npm run typecheck.')
  } finally {
    await rm(temporary, { recursive: true, force: true })
  }
}

main().catch((error) => {
  console.error(error instanceof Error ? error.message : String(error))
  process.exitCode = 1
})
