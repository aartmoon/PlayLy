import Phaser from 'phaser'
import { burst, createGame, hud, preloadSprites, renderDensity, sprites, touchButton } from '../playly'

const density = renderDensity()
const SIDE = 4
const INITIAL_MOVES = [1, 4, 6, 9, 11]

class Mosaic extends Phaser.Scene {
  preload() { preloadSprites(this) }

  create() {
    this.cameras.main.setOrigin(0, 0).setZoom(density)
    const state = Array.from({ length: SIDE * SIDE }, () => false)
    const title = hud(this, 'LUMEN GRID').setOrigin(0.5)
    const instructions = hud(this, 'Switch off every tile').setOrigin(0.5)
    const reset = touchButton(this, '↻', () => this.scene.restart())
    let won = false
    const tiles = state.map((_, index) => this.add.image(0, 0, 'playly-sprites', sprites.tile)
      .setInteractive().on('pointerdown', () => {
        if (won) return
        flip(index)
        paint()
        if (!state.some(Boolean)) {
          won = true
          instructions.setText('Grid cleared')
          burst(this, tiles[index].x, tiles[index].y)
        }
      }))
    const flip = (index: number) => {
      const x = index % SIDE
      const y = Math.floor(index / SIDE)
      for (const [dx, dy] of [[0, 0], [0, -1], [0, 1], [-1, 0], [1, 0]]) {
        const col = x + dx
        const row = y + dy
        if (col >= 0 && col < SIDE && row >= 0 && row < SIDE) {
          const neighbor = row * SIDE + col
          state[neighbor] = !state[neighbor]
        }
      }
    }
    const paint = () => tiles.forEach((tile, index) => {
      tile.setTint(state[index] ? 0xffdf84 : 0x587a9a).setAlpha(state[index] ? 1 : 0.55)
    })
    const layout = () => {
      const width = this.scale.width / density
      const height = this.scale.height / density
      const step = Math.min(76, (width - 24) / SIDE, (height - 120) / SIDE)
      tiles.forEach((tile, index) => {
        tile.setPosition(width / 2 + (index % SIDE - 1.5) * step,
          height / 2 + (Math.floor(index / SIDE) - 1.5) * step).setDisplaySize(step - 6, step - 6)
      })
      title.setPosition(width / 2, 20)
      instructions.setPosition(width / 2, 44)
      reset.setPosition(width / 2, height - 32)
    }
    INITIAL_MOVES.forEach(flip)
    paint()
    layout()
    this.scale.on('resize', layout)
    this.events.once('shutdown', () => this.scale.off('resize', layout))
  }
}

createGame({ backgroundColor: '#172540', pixelArt: true, scene: [Mosaic] }, density)
