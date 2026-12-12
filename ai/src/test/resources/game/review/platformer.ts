import Phaser from 'phaser'
import { createGame, hud, touchButton } from './playly'

const MAX_JUMPS = 2
const TOUCH_MOVEMENT = true
const RESTART_ENABLED = true
const COINS = 5

class RooftopCoins extends Phaser.Scene {
  create(): void {
    const { width, height } = this.scale
    const floor = height - 90
    const platforms = this.physics.add.staticGroup()
    platforms.add(this.add.rectangle(width / 2, floor + 10, width, 20, 0x688887))
    for (const [x, y] of [[width * 0.3, floor - 58], [width * 0.65, floor - 96]]) {
      platforms.add(this.add.rectangle(x, y, width * 0.24, 12, 0x688887))
    }

    const player = this.add.rectangle(28, floor - 24, 22, 24, 0xff9967)
    this.physics.add.existing(player)
    const body = player.body as Phaser.Physics.Arcade.Body
    body.setCollideWorldBounds(true)
    this.physics.add.collider(player, platforms)

    let collected = 0
    const score = hud(this, `Монеты 0 / ${COINS}`).setPosition(14, 14)
    hud(this, 'Собери пять монет').setPosition(14, 42)
    const coins = this.physics.add.staticGroup()
    for (const [x, y] of [
      [width * 0.18, floor - 18], [width * 0.3, floor - 82],
      [width * 0.65, floor - 120], [width * 0.78, floor - 18], [width * 0.91, floor - 18],
    ]) {
      coins.add(this.add.circle(x, y, 9, 0xffd065))
    }
    this.physics.add.overlap(player, coins, (_player, coin) => {
      coins.remove(coin as Phaser.GameObjects.GameObject, true, true)
      collected++
      score.setText(collected === COINS ? 'Победа — 5 / 5' : `Монеты ${collected} / ${COINS}`)
    })

    let jumpsLeft = MAX_JUMPS
    let jumpRequested = false
    let direction = 0
    const keyboard = this.input.keyboard
    const arrows = keyboard?.createCursorKeys()
    const jump = () => { jumpRequested = true }
    const stop = () => { direction = 0 }
    const restart = () => this.scene.restart()
    keyboard?.on('keydown-SPACE', jump)
    if (TOUCH_MOVEMENT) {
      this.input.addPointer()
      touchButton(this, '←', () => { direction = -1 }).setPosition(38, height - 38)
      touchButton(this, '→', () => { direction = 1 }).setPosition(103, height - 38)
      touchButton(this, '↑', jump).setPosition(width - 38, height - 38)
      this.input.on('pointerup', stop)
      this.input.on('pointerupoutside', stop)
    }
    if (RESTART_ENABLED) {
      touchButton(this, '↻', restart).setPosition(width / 2, height - 38)
      keyboard?.on('keydown-R', restart)
    }

    const move = () => {
      if (body.blocked.down && body.velocity.y >= 0) jumpsLeft = MAX_JUMPS
      const horizontal = arrows?.left.isDown ? -1 : arrows?.right.isDown ? 1 : direction
      body.setVelocityX(horizontal * 200)
      if (jumpRequested && jumpsLeft > 0) {
        body.setVelocityY(-520)
        jumpsLeft--
      }
      jumpRequested = false
    }
    this.events.on('update', move)
    this.events.once('shutdown', () => {
      this.events.off('update', move)
      keyboard?.off('keydown-SPACE', jump)
      keyboard?.off('keydown-R', restart)
      this.input.off('pointerup', stop)
      this.input.off('pointerupoutside', stop)
    })
  }
}

createGame({
  backgroundColor: '#182636',
  audio: { noAudio: true },
  physics: { default: 'arcade', arcade: { gravity: { x: 0, y: 1050 } } },
  scene: [RooftopCoins],
})
