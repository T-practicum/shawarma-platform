import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { createHash } from 'node:crypto'
import { spawnSync } from 'node:child_process'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import openapiTS, { astToString } from 'openapi-typescript'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const command = process.argv[2]
if (!['generate', 'check', 'lint'].includes(command)) throw new Error('Usage: node scripts/contract.mjs generate|check|lint')
const lock = JSON.parse(await readFile(path.join(root, 'docs/source-lock.json'), 'utf8'))
for (const entry of lock.files) {
  const bytes = await readFile(path.join(root, entry.destinationPath))
  if (bytes.length !== entry.bytes || createHash('sha256').update(bytes).digest('hex') !== entry.sha256) throw new Error(`Original changed: ${entry.destinationPath}`)
}
const contractPath = 'docs/api/client_api.yaml'
const contractSource = lock.files.find(entry => entry.destinationPath === contractPath)
const backendCommit = contractSource.sourceCommit ?? lock.repositories[contractSource.repository].commit
const contract = pathToFileURL(path.join(root, contractPath))
const ast = await openapiTS(contract, { defaultNonNullable: false })
const output = `// Generated from ${contractPath}; do not edit.\n// Backend: ${backendCommit}\n\n` + astToString(ast)
const destination = path.join(root, 'src/shared/api/generated/client.ts')
if (command === 'generate') {
  await mkdir(path.dirname(destination), { recursive: true })
  await writeFile(destination, output)
  console.log('Verified originals and generated Client API types.')
} else if (command === 'check') {
  if (await readFile(destination, 'utf8') !== output) throw new Error('Generated types differ; run npm run api:generate.')
  console.log('Verified original hashes and generated Client API types.')
} else {
  const manifest = JSON.parse(await readFile(path.join(root, 'node_modules/@redocly/cli/package.json'), 'utf8'))
  const executable = path.join(root, 'node_modules/@redocly/cli', manifest.bin.redocly)
  const result = spawnSync(process.execPath, [executable, 'lint', fileURLToPath(contract), '--format', 'summary'], { cwd: root, stdio: 'inherit', env: { ...process.env, REDOCLY_TELEMETRY: 'off' } })
  if (result.error) throw result.error
  if (result.status !== 0) throw new Error('Client API lint failed.')
  console.log('Verified original hashes, resolved references, and linted the Client API.')
}
