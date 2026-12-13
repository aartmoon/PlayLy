import { boardCell, cell, grid, ink, inside, play, point, tile } from './board'
import type { Campaign, Point, Theme } from './board'

type Lights = Theme & { size: number; scramble: number[]; moves: number; diagonal?: boolean }

export function launch(game: Lights | Campaign<Lights>) {
  return play<Lights>(game, (config, finish) => {
    const { size } = config
    const pattern = config.diagonal
      ? [[0, 0], [-1, -1], [1, -1], [-1, 1], [1, 1]]
      : [[0, 0], [-1, 0], [1, 0], [0, -1], [0, 1]]
    const lights = new Set<number>()
    let moves = 0
    const toggle = (p: Point) => {
      for (const [dx, dy] of pattern) {
        const neighbor = { x: p.x + dx, y: p.y + dy }
        if (!inside(neighbor, size)) continue
        const index = cell(neighbor, size)
        if (!lights.delete(index)) lights.add(index)
      }
    }
    for (const i of config.scramble) toggle(point(i, size))
    return {
      goal: config.diagonal ? 'Погаси поле: касание меняет диагонали' : 'Погаси поле: касание меняет крест',
      status: () => `Огоньки ${lights.size} · Ходы ${moves}/${config.moves}`,
      press(p) {
        toggle(boardCell(p, size))
        moves++
        if (!lights.size) finish('win')
        else if (moves === config.moves) finish('lose')
      },
      draw(g) {
        grid(g, size)
        for (const index of lights) {
          const p = point(index, size)
          tile(g, p, size, config.accent, 6)
          tile(g, p, size, ink.gold, 17)
        }
      },
    }
  })
}
