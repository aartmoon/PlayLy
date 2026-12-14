import Phaser from 'phaser'
import { createGame, hud, preloadSpaceArt, renderDensity, spaceArt, touchButton } from '../playly'

const density = renderDensity()

class Meteor extends Phaser.Scene {
  private course!: Phaser.GameObjects.Graphics
  private ship!: Phaser.GameObjects.Image
  private meteor!: Phaser.GameObjects.Image
  private gem!: Phaser.GameObjects.Image
  private score!: Phaser.GameObjects.Text
  private hint!: Phaser.GameObjects.Text
  private restart!: Phaser.GameObjects.Container
  private lane = 1
  private points = 0
  private fall = 0
  private ended = false

  preload() { preloadSpaceArt(this) }

  create() {
    this.cameras.main.setOrigin(0, 0).setZoom(density)
    this.lane = 1
    this.points = 0
    this.fall = 0
    this.ended = false
    const background = this.add.image(0, 0, spaceArt.background)
    this.course = this.add.graphics()
    this.ship = this.add.image(0, 0, spaceArt.atlas, spaceArt.ship).setDisplaySize(78, 78)
    this.meteor = this.add.image(0, 0, spaceArt.atlas, spaceArt.asteroid).setDisplaySize(68, 68)
    this.gem = this.add.image(0, 0, spaceArt.atlas, spaceArt.crystal).setDisplaySize(56, 56)
    this.score = hud(this, 'DUST RUN   /   0 of 8').setOrigin(0, 0.5).setFontStyle('bold')
    this.hint = hud(this, 'Tap lanes · Catch crystals · Dodge meteors')
      .setOrigin(0, 0.5).setFontSize(13).setColor('#a7bbd9')
    this.restart = touchButton(this, '↻', () => this.scene.restart()).setVisible(false)
    const steer = (lane: number) => {
      if (this.ended || lane === this.lane) return
      this.lane = lane
      this.drawCourse()
    }
    const tap = (pointer: Phaser.Input.Pointer) => {
      if (pointer.y < 68 * density) return
      steer(Phaser.Math.Clamp(Math.floor(pointer.x * 3 / this.scale.width), 0, 2))
    }
    const left = () => steer(Math.max(0, this.lane - 1))
    const right = () => steer(Math.min(2, this.lane + 1))
    const keyboard = this.input.keyboard
    this.input.on('pointerdown', tap)
    keyboard?.on('keydown-LEFT', left)
    keyboard?.on('keydown-RIGHT', right)
    const layout = () => {
      const width = this.scale.width / density
      const height = this.scale.height / density
      background.setPosition(width / 2, height / 2)
        .setScale(Math.max(width / background.width, height / background.height))
      this.score.setPosition(16, 22)
      this.hint.setPosition(16, 48)
      this.restart.setPosition(width / 2, height / 2)
      this.drawCourse()
      this.ship.setPosition(this.laneX(this.lane), height - 48)
    }
    layout()
    this.scale.on('resize', layout)
    this.events.once('shutdown', () => {
      this.scale.off('resize', layout)
      this.input.off('pointerdown', tap)
      keyboard?.off('keydown-LEFT', left)
      keyboard?.off('keydown-RIGHT', right)
    })
  }

  private laneX(lane: number): number {
    return (lane + 0.5) * this.scale.width / (3 * density)
  }

  private drawCourse() {
    const width = this.scale.width / density
    const height = this.scale.height / density
    const laneWidth = width / 3
    const trackTop = 68
    const g = this.course.clear()
    g.fillStyle(0x080f20, 0.87).fillRect(0, 0, width, trackTop)
    g.fillStyle(0x53dbd5, 0.09).fillRect(this.lane * laneWidth, trackTop, laneWidth, height - trackTop)
    g.lineStyle(1, 0x8dbabf, 0.42).lineBetween(0, trackTop, width, trackTop)
    for (let lane = 1; lane <= 2; lane++) {
      for (let y = trackTop + 12; y + 10 < height; y += 24) {
        g.lineBetween(lane * laneWidth, y, lane * laneWidth, y + 10)
      }
    }
    g.fillStyle(0x75e7df).fillRoundedRect(this.laneX(this.lane) - 16, height - 19, 32, 3, 1)
  }

  update(_time: number, delta: number) {
    if (this.ended) return
    const height = this.scale.height / density
    const danger = this.points % 3
    const target = (danger + 1) % 3
    this.fall += Math.min(delta, 40) / 1550
    const y = Phaser.Math.Linear(105, height - 48, this.fall)
    this.ship.setPosition(this.laneX(this.lane), height - 48)
    this.meteor.setPosition(this.laneX(danger), y)
    this.gem.setPosition(this.laneX(target), y)
    if (y < this.ship.y) return
    this.fall = 0
    if (this.lane === target) {
      const pulse = this.add.circle(this.gem.x, this.gem.y, 13)
        .setStrokeStyle(2, 0x8fffea).setDepth(2)
      this.tweens.add({ targets: pulse, scale: 2.8, alpha: 0, duration: 260, onComplete: () => pulse.destroy() })
      this.points++
      this.score.setText('DUST RUN   /   ' + this.points + ' of 8')
    }
    if (this.lane === danger || this.points === 8) {
      this.ended = true
      this.score.setText(this.points === 8 ? 'ROUTE COMPLETE' : 'METEOR STRIKE')
      this.hint.setText('Tap ↻ to fly again')
      this.restart.setVisible(true)
    }
  }
}

createGame({ type: Phaser.CANVAS, backgroundColor: '#101b32', scene: [Meteor] }, density)
