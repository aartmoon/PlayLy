import { clamp, dot, ink, play, SIZE } from './board'
import type { Campaign, Point, Theme } from './board'

type Platform = { x: number; y: number; width: number }
type Platformer = Theme & { platforms: Platform[]; coins: Point[]; exit: Point; jump: number }

export function launch(game: Platformer | Campaign<Platformer>) {
  return play<Platformer>(game, (config, finish) => {
    const radius = 9
    let x = 25
    let y = 321
    let velocity = 0
    let direction = 0
    let drive = 0
    let grounded = true
    let coins = [...config.coins]
    const platforms = [{ x: 0, y: 330, width: SIZE }, ...config.platforms]
    return {
      goal: 'Собери кристаллы и коснись маяка',
      controls: ['left', 'action', 'right'],
      status: () => `Кристаллы ${config.coins.length - coins.length}/${config.coins.length}`,
      move(move) {
        if (move === 'left' || move === 'right') {
          direction = move === 'left' ? -1 : 1
          drive = 0.28
        }
        if (move === 'action' && grounded) {
          velocity = -config.jump
          grounded = false
        }
      },
      tick(seconds) {
        if (drive > 0) {
          x = clamp(x + direction * 165 * seconds, radius, SIZE - radius)
          drive -= seconds
        }
        const previousFeet = y + radius
        velocity += 620 * seconds
        y += velocity * seconds
        grounded = false
        const landing = platforms.filter(p => previousFeet <= p.y && y + radius >= p.y
          && x > p.x - radius / 2 && x < p.x + p.width + radius / 2)
          .sort((a, b) => a.y - b.y)[0]
        if (landing) {
          y = landing.y - radius
          velocity = 0
          grounded = true
        }
        coins = coins.filter(coin => Math.hypot(x - coin.x, y - coin.y) > 22)
        if (!coins.length && Math.hypot(x - config.exit.x, y - config.exit.y) < 23) finish('win')
      },
      draw(g) {
        for (const p of platforms) g.fillStyle(ink.wall).fillRoundedRect(p.x, p.y, p.width, 12, 4)
        for (const coin of coins) dot(g, coin, 7, ink.gold)
        dot(g, config.exit, 13, coins.length ? ink.wall : 0x83ef9a)
        dot(g, { x, y }, radius, config.accent)
      },
    }
  })
}
