import { spawnSync } from 'node:child_process'
import { createServer } from 'node:http'
import { readFile, readdir, mkdir, writeFile, copyFile, cp, symlink } from 'node:fs/promises'
import { dirname, extname, join, resolve, sep } from 'node:path'
import { createRequire } from 'node:module'
import ts from 'typescript'

const { chromium, devices } = createRequire('/browser/package.json')('playwright')
const work = '/work'
const dist = join(work, 'dist')
const mime = new Map([
  ['.html', 'text/html; charset=utf-8'],
  ['.css', 'text/css; charset=utf-8'],
  ['.js', 'text/javascript; charset=utf-8'],
  ['.png', 'image/png'],
  ['.jpg', 'image/jpeg'],
  ['.json', 'application/json'],
])
const maxArtifactSize = 16 * 1024 * 1024
const blockedBrowserNames = new Set([
  'fetch', 'XMLHttpRequest', 'WebSocket', 'EventSource', 'sendBeacon', 'RTCPeerConnection',
  'Worker', 'SharedWorker', 'serviceWorker', 'eval', 'Function', 'importScripts', 'postMessage',
  'localStorage', 'sessionStorage', 'indexedDB', 'cookie', 'clipboard', 'mediaDevices', 'geolocation',
])

class RejectedGame extends Error {
  constructor(code, stage, message) {
    super(`[runner:${stage}] ${message}`)
    this.code = code
  }
}

function verifyImports(files) {
  const allowedPaths = new Set(files.map(file => resolve(work, file.path)))
  const sdk = join(work, 'src/playly')
  for (const { path, content } of files) {
    const source = ts.createSourceFile(path, content, ts.ScriptTarget.ES2020, true)
    const reject = message => { throw new RejectedGame(20, 'imports', path + ': ' + message) }
    const location = resolve(work, path)
    if (location === sdk + '.ts' || location.startsWith(sdk + sep)) reject('The PlayLy SDK path is reserved.')
    const base = dirname(resolve(work, path))
    if (source.referencedFiles.length || source.typeReferenceDirectives.length || source.libReferenceDirectives.length) {
      reject('Triple-slash references are disabled.')
    }
    function visit(node) {
      const property = ts.isElementAccessExpression(node) && ts.isStringLiteral(node.argumentExpression)
        ? node.argumentExpression.text : ''
      if ((ts.isIdentifier(node) && blockedBrowserNames.has(node.text)) || blockedBrowserNames.has(property)) {
        reject('A browser API outside the game contract is disabled.')
      }
      if (ts.isImportEqualsDeclaration(node) || (ts.isMetaProperty(node) && node.keywordToken === ts.SyntaxKind.ImportKeyword)) {
        reject('Use standard static imports.')
      }
      if (ts.isCallExpression(node) && (node.expression.kind === ts.SyntaxKind.ImportKeyword
          || (ts.isIdentifier(node.expression) && node.expression.text === 'require'))) {
        reject('Use static imports only.')
      }
      if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) {
        const specifier = node.moduleSpecifier?.text
        if (specifier && specifier !== 'phaser') {
          const target = resolve(base, specifier)
          if (!/^\.\.?\//.test(specifier) || !target.startsWith(join(work, 'src') + sep)
              || (target !== sdk && target !== join(sdk, 'index') && target !== join(sdk, 'index.ts')
                  && ![target, target + '.ts', join(target, 'index.ts')].some(file => allowedPaths.has(file)))) {
            reject('Import must resolve to Phaser or a generated file: ' + specifier)
          }
        }
      }
      ts.forEachChild(node, visit)
    }
    visit(source)
  }
}

function runTool(name, stage, tool, args) {
  const result = spawnSync(process.execPath, [tool, ...args], {
    cwd: work, encoding: 'utf8', maxBuffer: 1024 * 1024,
  })
  if (result.error?.code === 'ENOBUFS') {
    throw new RejectedGame(20, stage, name + ' exceeded its output limit.')
  }
  if (result.error) throw result.error
  if (result.status !== 0) {
    throw new RejectedGame(20, stage, (result.stderr + '\n' + result.stdout).trim().slice(0, 6000))
  }
}

async function build(files, art) {
  verifyImports(files)
  for (const name of ['index.html', 'shell.css', 'tsconfig.json', 'vite.config.ts', 'package.json']) {
    await copyFile(join('/runner', name), join(work, name))
  }
  await symlink('/runner/node_modules', join(work, 'node_modules'), 'dir')
  await cp('/runner/playly', join(work, 'src/playly'), { recursive: true })
  for (const { path, content } of files) {
    const target = resolve(work, path)
    if (!target.startsWith(join(work, 'src') + sep) || !target.endsWith('.ts')) {
      throw new Error('Invalid runner input path.')
    }
    await mkdir(dirname(target), { recursive: true })
    await writeFile(target, content, { flag: 'wx' })
  }
  if (Object.keys(art).length) {
    const folder = join(work, 'public/playly-art')
    await mkdir(folder, { recursive: true })
    const sprites = {}
    let background = false
    for (const [name, content] of Object.entries(art)) {
      if (name !== 'background.jpg' && !/^[a-z][a-z0-9_]{0,31}\.png$/.test(name)) {
        throw new Error('Invalid artwork path.')
      }
      const bytes = Buffer.from(content, 'base64')
      if (name === 'background.jpg') background = true
      else sprites[name.slice(0, -4)] = { width: bytes.readUInt32BE(16), height: bytes.readUInt32BE(20) }
      await writeFile(join(folder, name), bytes, { flag: 'wx' })
    }
    const manifest = JSON.stringify({ sprites, background })
    await writeFile(join(folder, 'manifest.json'), manifest)
    await writeFile(join(work, 'src/playly/generated-art.json'), manifest)
  }
  runTool('TypeScript', 'typescript', '/runner/node_modules/typescript/bin/tsc', ['--noEmit'])
  runTool('Vite', 'vite', '/runner/node_modules/vite/bin/vite.js', ['build', '--configLoader', 'runner'])
}

async function testGame() {
  const server = createServer(async (request, response) => {
    try {
      const { pathname } = new URL(request.url, 'http://localhost')
      const file = resolve(dist, '.' + (pathname === '/' ? '/index.html' : pathname))
      if (!file.startsWith(dist + sep)) throw new Error('Invalid path')
      const body = await readFile(file)
      response.writeHead(200, { 'Content-Type': mime.get(extname(file)) ?? 'application/octet-stream' })
      response.end(body)
    } catch {
      response.writeHead(404).end()
    }
  })
  await new Promise((listen, reject) => {
    server.once('error', reject)
    server.listen(0, '127.0.0.1', listen)
  })
  let browser
  try {
    browser = await chromium.launch({ timeout: 0, args: ['--enable-unsafe-swiftshader'] })
    const origin = 'http://127.0.0.1:' + server.address().port
    const page = await browser.newPage({ ...devices['Pixel 7 landscape'], serviceWorkers: 'block' })
    return await exercise(page, origin)
  } finally {
    try {
      await browser?.close()
    } finally {
      server.close()
    }
  }
}

async function exercise(page, origin) {
  const errors = []
  let markFailure
  const failure = new Promise(resolve => { markFailure = resolve })
  const addError = (kind, message) => {
    if (errors.length < 10) errors.push({ kind, message: message.slice(0, 450) })
    markFailure()
  }
  page.on('pageerror', error => addError('page-error', error.message))
  page.on('crash', () => addError('page-crash', 'Browser page crashed.'))
  page.on('console', entry => { if (entry.type() === 'error') addError('console', entry.text()) })
  page.on('response', response => {
    if (response.status() >= 400) addError('resource', 'HTTP ' + response.status() + ' ' + new URL(response.url()).pathname)
  })
  await page.route('**/*', route => {
    if (new URL(route.request().url()).origin === origin) return route.continue()
    addError('resource', 'Game requested a resource outside its package.')
    return route.abort()
  })
  let cover
  let step = 'load'
  try {
    const startup = page.goto(origin + '/index.html', { waitUntil: 'load', timeout: 0 }).then(async () => {
      step = 'canvas'
      await page.locator('#game canvas').first().waitFor({ state: 'visible', timeout: 0 })
      return true
    })
    if (!await Promise.race([startup, failure])) throw new Error(errors[0].message)
    const canvas = page.locator('#game canvas').first()
    step = 'touch'
    try {
      await canvas.tap({ force: true, timeout: 1000 })
    } catch (error) {
      if (error.name !== 'TimeoutError') throw error
    }
    await page.waitForTimeout(500)
    step = 'canvas'
    if (!await canvas.isVisible() || page.url() !== origin + '/index.html') {
      throw new Error('The game canvas disappeared or the game navigated away.')
    }
    if (errors.length === 0) {
      try {
        cover = (await page.screenshot({ type: 'jpeg', quality: 70, scale: 'css', timeout: 2500 })).toString('base64')
      } catch (error) {
        if (error.name !== 'TimeoutError') throw error
      }
    }
  } catch (error) {
    if (errors.length === 0) addError(step, error.message)
  }
  if (errors.length) {
    throw new RejectedGame(21, `landscape.${errors[0].kind}`, errors.map(error => error.message).join('\n'))
  }
  return cover
}

async function pack() {
  const files = []
  let size = 0
  async function walk(directory, prefix = '') {
    for (const entry of await readdir(directory, { withFileTypes: true })) {
      const target = join(directory, entry.name)
      const path = prefix + entry.name
      if (entry.isDirectory()) {
        await walk(target, path + '/')
      } else if (entry.isFile()) {
        const data = await readFile(target)
        size += data.length
        if (size > maxArtifactSize || files.length === 512) {
          throw new RejectedGame(20, 'package', 'The compiled game exceeds the package limits.')
        }
        files.push({ path, data: data.toString('base64') })
      } else {
        throw new Error('Unexpected entry in dist.')
      }
    }
  }
  await walk(dist)
  return files
}

try {
  const chunks = []
  let size = 0
  for await (const chunk of process.stdin) {
    size += chunk.length
    if (size > 2 * 1024 * 1024) throw new Error('Runner input is too large.')
    chunks.push(chunk)
  }
  const input = JSON.parse(Buffer.concat(chunks).toString('utf8'))
  if (Array.isArray(input)) await build(input, {})
  else await build(input.files, input.art)
  const cover = await testGame()
  process.stdout.write(JSON.stringify({ files: await pack(), smokePassed: true, cover: cover ?? null }))
} catch (error) {
  console.error((error.message || 'Game runner failed.').slice(0, 6000))
  process.exitCode = error instanceof RejectedGame ? error.code : 1
}
