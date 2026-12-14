import Phaser from 'phaser'
import { spritesheet } from './sprites'
import spaceSprites from './art/space-sprites.png?inline'
import spaceNebula from './art/space-nebula.jpg?inline'

type GameArtManifest = { sprites: Record<string, { width: number; height: number }>; background: boolean }

const gameArtFiles = import.meta.glob<GameArtManifest>('./generated-art.json', { eager: true, import: 'default' })
const gameArt = gameArtFiles['./generated-art.json']

/** Queue the generated files available in this package. Call from preload. */
export function preloadGameArt(scene: Phaser.Scene): void {
  if (!gameArt) return
  const loadType = scene.load.imageLoadType
  scene.load.imageLoadType = 'HTMLImageElement'
  for (const name of Object.keys(gameArt.sprites)) {
    if (!scene.textures.exists('game-art-' + name)) scene.load.image('game-art-' + name, './playly-art/' + name + '.png')
  }
  if (gameArt.background && !scene.textures.exists('game-art-background')) {
    scene.load.image('game-art-background', './playly-art/background.jpg')
  }
  scene.load.imageLoadType = loadType
}

/** Resolve a generated texture after preload, or let the scene use its own fallback. */
export function gameArtTexture(scene: Phaser.Scene, name: string): string | undefined {
  const key = 'game-art-' + name
  return scene.textures.exists(key) ? key : undefined
}

export const spaceArt = {
  atlas: 'playly-space-sprites', background: 'playly-space-nebula',
  ship: 'ship', asteroid: 'asteroid', crystal: 'crystal',
} as const

/** Load the illustrated space kit in preload. Use the named frames with spaceArt.atlas. */
export function preloadSpaceArt(scene: Phaser.Scene): void {
  const { atlas, background, ship, asteroid, crystal } = spaceArt
  if (!scene.textures.exists(atlas)) {
    scene.load.once('filecomplete-image-' + atlas, () => {
      const texture = scene.textures.get(atlas)
      const source = texture.getSourceImage()
      const width = Math.floor(source.width / 2)
      const height = Math.floor(source.height / 2)
      texture.add(ship, 0, 0, 0, width, height)
      texture.add(asteroid, 0, width, 0, width, height)
      texture.add(crystal, 0, 0, height, width, height)
    })
    scene.load.image(atlas, spaceSprites)
  }
  if (!scene.textures.exists(background)) scene.load.image(background, spaceNebula)
}

/** Select once at launch. Cap density and framebuffer area so a phone can still render smoothly. */
export function renderDensity(): number {
  const screenArea = Math.max(1, window.screen.width * window.screen.height)
  return Math.max(1, Math.min(window.devicePixelRatio || 1, 2, Math.sqrt(3_000_000 / screenArea)))
}

/**
 * With density > 1, Phaser's scale dimensions and raw pointer coordinates are in backing pixels.
 * A screen-aligned scene can use a camera at origin (0, 0) with zoom = density, lay out in
 * scale.width / density and scale.height / density, and map raw input with camera.getWorldPoint.
 * The default uses Phaser's logical RESIZE mode for existing scenes.
 */
export function createGame(config: Phaser.Types.Core.GameConfig, density = 1): Phaser.Game {
  const gameConfig: Phaser.Types.Core.GameConfig = {
    type: Phaser.AUTO,
    banner: false,
    ...config,
    parent: 'game',
    scale: { ...config.scale, mode: Phaser.Scale.RESIZE },
  }
  if (density <= 1) return new Phaser.Game(gameConfig)

  const host = document.getElementById('game')
  if (!host) throw new Error('The PlayLy game host is missing.')
  const dimensions = () => ({
    width: Math.max(1, Math.round(host.clientWidth * density)),
    height: Math.max(1, Math.round(host.clientHeight * density)),
  })
  return new Phaser.Game({
    ...gameConfig,
    scale: {
      ...config.scale, ...dimensions(), mode: Phaser.Scale.NONE, zoom: 1, autoCenter: Phaser.Scale.NO_CENTER,
    },
    callbacks: {
      ...config.callbacks,
      postBoot(game) {
        game.canvas.style.width = '100%'
        game.canvas.style.height = '100%'
        game.scale.refresh()
        const observer = new ResizeObserver(() => {
          const { width, height } = dimensions()
          if (width !== game.scale.width || height !== game.scale.height) game.scale.resize(width, height)
        })
        observer.observe(host)
        game.events.once(Phaser.Core.Events.DESTROY, () => observer.disconnect())
        config.callbacks?.postBoot?.(game)
      },
    },
  })
}

export function preloadSprites(scene: Phaser.Scene): void {
  if (!scene.textures.exists('playly-sprites')) {
    scene.load.spritesheet('playly-sprites', spritesheet, { frameWidth: 16, frameHeight: 16 })
  }
}

export const sprites = { ship: 0, gem: 1, asteroid: 2, tile: 3, gemLit: 4 } as const

export function gemAnimation(scene: Phaser.Scene): string {
  const key = 'playly-gem-shine'
  if (!scene.anims.exists(key)) {
    scene.anims.create({
      key,
      frames: [sprites.gem, sprites.gemLit].map(frame => ({ key: 'playly-sprites', frame })),
      frameRate: 4,
      repeat: -1,
    })
  }
  return key
}

export function hud(scene: Phaser.Scene, text: string): Phaser.GameObjects.Text {
  return scene.add.text(0, 0, text, {
    fontFamily: 'system-ui, sans-serif',
    fontSize: '18px',
    resolution: renderDensity(),
    color: '#fff4e2',
  }).setDepth(10)
}

export function touchButton(scene: Phaser.Scene, label: string, press: () => void): Phaser.GameObjects.Container {
  const background = scene.add.rectangle(0, 0, 56, 48, 0x263953).setStrokeStyle(1, 0x7c9cbd)
  const caption = hud(scene, label).setOrigin(0.5)
  const button = scene.add.container(0, 0, [background, caption])
    .setSize(56, 48).setDepth(11).setInteractive()
  button.on('pointerdown', press)
  return button
}

export function burst(scene: Phaser.Scene, x: number, y: number): void {
  const particles = scene.add.particles(x, y, 'playly-sprites', {
    frame: sprites.gemLit,
    lifespan: 280,
    speed: { min: 40, max: 135 },
    scale: { start: 0.35, end: 0 },
    emitting: false,
    maxParticles: 8,
  }).setDepth(9)
  particles.once(Phaser.GameObjects.Particles.Events.COMPLETE, () => particles.destroy())
  particles.explode(8)
}

const checkpointSlot = /^[a-z0-9][a-z0-9_-]{0,47}$/
const checkpointStore = 'levels'
const maxCheckpoint = 9999

function openCheckpoints(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = window.indexedDB.open('playly-checkpoints', 1)
    request.onupgradeneeded = () => { request.result.createObjectStore(checkpointStore) }
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}

function validCheckpoint(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= 0 && value <= maxCheckpoint
}

/** Number of completed levels in this game version. Returns 0 when there is no usable save. */
export async function loadCheckpoint(slot = 'campaign'): Promise<number> {
  if (!checkpointSlot.test(slot)) return 0
  let database: IDBDatabase | undefined
  try {
    database = await openCheckpoints()
    const request = database.transaction(checkpointStore).objectStore(checkpointStore).get(slot)
    const value: unknown = await new Promise((resolve, reject) => {
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })
    return validCheckpoint(value) ? value : 0
  } catch {
    return 0
  } finally {
    database?.close()
  }
}

/** Advance a saved checkpoint, or save 0 when the player starts over. Resolves after commit. */
export async function saveCheckpoint(completedLevels: number, slot = 'campaign'): Promise<boolean> {
  if (!checkpointSlot.test(slot) || !validCheckpoint(completedLevels)) return false
  let database: IDBDatabase | undefined
  try {
    database = await openCheckpoints()
    const transaction = database.transaction(checkpointStore, 'readwrite', { durability: 'strict' })
    const store = transaction.objectStore(checkpointStore)
    return await new Promise(resolve => {
      transaction.oncomplete = () => resolve(true)
      transaction.onabort = () => resolve(false)
      if (completedLevels === 0) {
        store.delete(slot)
      } else {
        const previous = store.get(slot)
        previous.onsuccess = () => {
          const value: unknown = previous.result
          if (!validCheckpoint(value) || completedLevels > value) store.put(completedLevels, slot)
        }
      }
    })
  } catch {
    return false
  } finally {
    database?.close()
  }
}
