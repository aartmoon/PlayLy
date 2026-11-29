import Phaser from 'phaser'
import { spritesheet } from './sprites'

// Logical pixels follow the CSS viewport without multiplying by device pixel ratio.
export function createGame(config: Phaser.Types.Core.GameConfig): Phaser.Game {
  return new Phaser.Game({
    type: Phaser.AUTO,
    banner: false,
    ...config,
    parent: 'game',
    scale: { ...config.scale, mode: Phaser.Scale.RESIZE },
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
