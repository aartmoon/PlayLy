import Phaser from 'phaser'
import { burst, createGame, gemAnimation, hud, preloadSprites, renderDensity, sprites, touchButton } from '../playly'

const density = renderDensity()

class Meteor extends Phaser.Scene {
  private ship!: Phaser.GameObjects.Image
  private meteor!: Phaser.GameObjects.Image
  private gem!: Phaser.GameObjects.Sprite
  private score!: Phaser.GameObjects.Text
  private restart!: Phaser.GameObjects.Container
  private lane = 1
  private points = 0
  private fall = 0
  private ended = false

  preload() { preloadSprites(this) }

  create() {
    this.cameras.main.setOrigin(0, 0).setZoom(density)
    this.lane = 1
    this.points = 0
    this.fall = 0
    this.ended = false
    this.ship = this.add.image(0, 0, 'playly-sprites', sprites.ship).setScale(2.5)
    this.meteor = this.add.image(0, 0, 'playly-sprites', sprites.asteroid).setScale(2.5)
    this.gem = this.add.sprite(0, 0, 'playly-sprites', sprites.gem).setScale(2).play(gemAnimation(this))
    this.score = hud(this, 'DUST RUN  ·  0 / 8').setPosition(16, 16)
    const hint = hud(this, 'Tap a lane to steer').setOrigin(0.5, 0)
    this.restart = touchButton(this, '↻', () => this.scene.restart()).setVisible(false)
    this.input.on('pointerdown', (pointer: Phaser.Input.Pointer) => {
      this.lane = Math.min(2, Math.floor(pointer.x * 3 / this.scale.width))
    })
    this.input.keyboard?.on('keydown-LEFT', () => { this.lane = Math.max(0, this.lane - 1) })
    this.input.keyboard?.on('keydown-RIGHT', () => { this.lane = Math.min(2, this.lane + 1) })
    const layout = () => {
      hint.setPosition(this.scale.width / (2 * density), 54)
      this.restart.setPosition(this.scale.width / (2 * density), this.scale.height / (2 * density))
    }
    layout()
    this.scale.on('resize', layout)
    this.events.once('shutdown', () => this.scale.off('resize', layout))
  }

  update(_time: number, delta: number) {
    if (this.ended) return
    const width = this.scale.width / density
    const height = this.scale.height / density
    const laneX = (lane: number) => (lane + 0.5) * width / 3
    const danger = this.points % 3
    const target = (danger + 1) % 3
    this.fall += Math.min(delta, 40) / 1550
    const y = this.fall * height
    this.ship.setPosition(laneX(this.lane), height - 55)
    this.meteor.setPosition(laneX(danger), y)
    this.gem.setPosition(laneX(target), y)
    if (y < this.ship.y) return
    this.fall = 0
    if (this.lane === target) {
      burst(this, this.gem.x, this.gem.y)
      this.points++
      this.score.setText('DUST RUN  ·  ' + this.points + ' / 8')
    }
    if (this.lane === danger || this.points === 8) {
      this.ended = true
      this.score.setText(this.points === 8 ? 'Route complete' : 'Meteor strike')
      this.restart.setVisible(true)
    }
  }
}

createGame({ backgroundColor: '#101b32', pixelArt: true, scene: [Meteor] }, density)
