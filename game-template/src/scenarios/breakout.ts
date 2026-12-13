import { clamp, dot, ink, play, SIZE } from './board'
import type { Campaign, Theme } from './board'

type Breakout = Theme & { rows: number; columns: number; speed: number; paddle: number; lives: number; tough?: boolean }
const PADDLE_Y = 328
const RADIUS = 6

export function launch(game: Breakout | Campaign<Breakout>) {
  return play<Breakout>(game, (config, finish) => {
    const width = (SIZE - 16) / config.columns
    const half = config.paddle / 2
    const bricks = Array.from({ length: config.rows * config.columns }, (_, i) => ({
      x: 8 + i % config.columns * width, y: 28 + Math.floor(i / config.columns) * 23,
      hp: config.tough && i < config.columns ? 2 : 1,
    }))
    let paddle = SIZE / 2
    let x = paddle
    let y = PADDLE_Y - 15
    let vx = config.speed * 0.54
    let vy = -config.speed
    let lives = config.lives
    const aim = (position: number) => { paddle = clamp(position, half, SIZE - half) }
    const step = (dt: number) => {
      const previousY = y
      x += vx * dt
      y += vy * dt
      if (x <= RADIUS || x >= SIZE - RADIUS) {
        x = clamp(x, RADIUS, SIZE - RADIUS)
        vx = x === RADIUS ? Math.abs(vx) : -Math.abs(vx)
      }
      if (y <= RADIUS) { y = RADIUS; vy = Math.abs(vy) }
      if (vy > 0 && previousY + RADIUS <= PADDLE_Y && y + RADIUS >= PADDLE_Y && Math.abs(x - paddle) <= half + RADIUS) {
        y = PADDLE_Y - RADIUS
        vy = -Math.abs(vy)
        vx = config.speed * clamp((x - paddle) / half, -1, 1)
      }
      const hit = bricks.find(b => b.hp && x + RADIUS > b.x && x - RADIUS < b.x + width - 4
        && y + RADIUS > b.y && y - RADIUS < b.y + 18)
      if (hit) {
        hit.hp--
        if (previousY >= hit.y + 18 || previousY <= hit.y) {
          y = vy < 0 ? hit.y + 18 + RADIUS : hit.y - RADIUS
          vy *= -1
        } else {
          x = vx < 0 ? hit.x + width - 4 + RADIUS : hit.x - RADIUS
          vx *= -1
        }
        if (bricks.every(b => b.hp === 0)) { finish('win'); return false }
      }
      if (y > SIZE + RADIUS) {
        if (--lives === 0) { finish('lose'); return false }
        x = paddle
        y = PADDLE_Y - 15
        vx = config.speed * (paddle < SIZE / 2 ? 0.54 : -0.54)
        vy = -config.speed
      }
      return true
    }
    return {
      goal: 'Разбей блоки, отбивая шар платформой',
      controls: ['left', 'right'],
      status: () => `Блоки ${bricks.filter(b => b.hp > 0).length} · Жизни ${lives}`,
      press(p) { aim(p.x) },
      move(move) { aim(paddle + (move === 'left' ? -1 : 1) * 38) },
      tick(seconds) {
        const steps = Math.ceil(seconds / 0.008)
        for (let i = 0; i < steps; i++) if (!step(seconds / steps)) break
      },
      draw(g) {
        for (const b of bricks) if (b.hp) g.fillStyle(b.hp > 1 ? ink.danger : config.accent)
          .fillRoundedRect(b.x, b.y, width - 4, 18, 4)
        g.fillStyle(ink.text).fillRoundedRect(paddle - half, PADDLE_Y, half * 2, 9, 4)
        dot(g, { x, y }, RADIUS, ink.gold)
      },
    }
  })
}
