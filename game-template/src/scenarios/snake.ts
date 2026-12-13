import { arrows, direction, grid, ink, inside, play, point, same, shuffled, tile } from './board'
import type { Campaign, Point, Theme } from './board'

type Snake = Theme & { size: number; goal: number; interval: number; walls: number[]; wrap?: boolean }

export function launch(game: Snake | Campaign<Snake>) {
  return play<Snake>(game, (config, finish) => {
    const { size } = config
    const center = Math.floor(size / 2)
    const body = [{ x: center, y: center }, { x: center - 1, y: center }]
    const walls = config.walls.map(i => point(i, size))
    const free = () => shuffled(Array.from({ length: size * size }, (_, i) => point(i, size)))
      .find(p => !walls.some(w => same(w, p)) && !body.some(segment => same(segment, p)))
    let fruit = free()
    let heading: Point = direction.right
    let next = heading
    let time = 0
    let score = 0
    return {
      goal: config.wrap ? 'Собирай фрукты, проходя сквозь края' : 'Собирай фрукты и обходи препятствия',
      controls: arrows,
      status: () => `Фрукты ${score}/${config.goal}`,
      move(move) {
        if (move === 'action') return
        const d = direction[move]
        if (d.x !== -heading.x || d.y !== -heading.y) next = d
      },
      tick(seconds) {
        time += seconds
        if (time < config.interval) return
        time -= config.interval
        heading = next
        const p = { x: body[0].x + heading.x, y: body[0].y + heading.y }
        if (config.wrap) {
          p.x = (p.x + size) % size
          p.y = (p.y + size) % size
        }
        const grows = fruit && same(p, fruit)
        if (!inside(p, size) || walls.some(w => same(w, p))
          || body.slice(0, grows ? body.length : -1).some(segment => same(segment, p))) return finish('lose')
        body.unshift(p)
        if (grows) {
          score++
          fruit = free()
          if (score >= config.goal || !fruit) finish('win')
        } else body.pop()
      },
      draw(g) {
        grid(g, size)
        for (const wall of walls) tile(g, wall, size, ink.wall)
        body.forEach((p, index) => tile(g, p, size, index === 0 ? ink.text : config.accent))
        if (fruit) tile(g, fruit, size, ink.gold, 8)
      },
    }
  })
}
