import { dot, ink, play, shuffled, SIZE } from './board'
import type { Campaign, Point, Theme } from './board'

type Targets = Theme & { targetCount: number; decoys: number; seconds: number; radius: number; moving?: boolean }
const SLOTS: Point[] = Array.from({ length: 16 }, (_, i) => ({ x: 45 + i % 4 * 90, y: 45 + Math.floor(i / 4) * 90 }))

export function launch(game: Targets | Campaign<Targets>) {
  return play<Targets>(game, (config, finish) => {
    let score = 0
    let time = config.seconds
    let elapsed = 0
    let positions = shuffled(SLOTS).slice(0, config.decoys + 1)
    const center = (slot: Point, index: number) => ({
      x: slot.x + (config.moving ? Math.sin(elapsed * 4 + index) * 16 : 0),
      y: slot.y + (config.moving ? Math.cos(elapsed * 3 + index) * 12 : 0),
    })
    return {
      goal: 'Касайся светлых целей, избегай красных',
      status: () => `Цели ${score}/${config.targetCount} · ${Math.ceil(time)} с`,
      tick(seconds) {
        elapsed += seconds
        time = Math.max(0, time - seconds)
        if (time === 0) finish('lose')
      },
      press(p) {
        const index = positions.findIndex((slot, i) => {
          const q = center(slot, i)
          return Math.hypot(p.x - q.x, p.y - q.y) <= config.radius
        })
        if (index === 0) {
          if (++score === config.targetCount) finish('win')
          else positions = shuffled(SLOTS).slice(0, config.decoys + 1)
        } else if (index > 0) {
          time = Math.max(0, time - 2)
          if (time === 0) finish('lose')
        }
      },
      draw(g) {
        g.lineStyle(2, ink.wall).strokeRoundedRect(1, 1, SIZE - 2, SIZE - 2, 10)
        positions.forEach((slot, index) => {
          const p = center(slot, index)
          dot(g, p, config.radius, index === 0 ? config.accent : ink.danger)
          if (index === 0) dot(g, p, 5, ink.floor)
          else g.lineStyle(3, ink.floor)
            .lineBetween(p.x - 6, p.y - 6, p.x + 6, p.y + 6)
            .lineBetween(p.x - 6, p.y + 6, p.x + 6, p.y - 6)
        })
      },
    }
  })
}
