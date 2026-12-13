import { boardCell, cell, dot, grid, ink, play, point, shuffled, SIZE, tile } from './board'
import type { Campaign, Theme } from './board'

type Memory = Theme & { size: number; attempts: number; revealSeconds: number }

export function launch(game: Memory | Campaign<Memory>) {
  return play<Memory>(game, (config, finish) => {
    const { size } = config
    const unit = SIZE / size
    const cards = shuffled(Array.from({ length: size * size }, (_, i) => Math.floor(i / 2)))
    const matched = new Set<number>()
    let open: number[] = []
    let pairs = 0
    let turns = 0
    let time = 0
    return {
      goal: 'Открой все пары одинаковых карточек',
      status: () => `Пары ${pairs}/${cards.length / 2} · Попытки ${turns}/${config.attempts}`,
      press(p) {
        const card = cell(boardCell(p, size), size)
        if (open.length === 2 || open.includes(card) || matched.has(card)) return
        open.push(card)
        if (open.length !== 2) return
        turns++
        const [first, second] = open
        if (cards[first] === cards[second]) {
          matched.add(first)
          matched.add(second)
          pairs++
          open = []
          if (matched.size === cards.length) return finish('win')
        } else {
          time = config.revealSeconds
          return
        }
        if (turns === config.attempts) finish('lose')
      },
      tick(seconds) {
        if (open.length !== 2) return
        time -= seconds
        if (time <= 0) {
          open = []
          if (turns === config.attempts) finish('lose')
        }
      },
      draw(g) {
        grid(g, size)
        cards.forEach((value, index) => {
          const p = point(index, size)
          if (!matched.has(index) && !open.includes(index)) {
            tile(g, p, size, ink.wall, 6)
            dot(g, { x: (p.x + 0.5) * unit, y: (p.y + 0.5) * unit }, 4, config.accent)
            return
          }
          tile(g, p, size, matched.has(index) ? 0x265749 : config.accent, 6)
          // Five pips encode each pair independently of color.
          for (let bit = 0; bit < 5; bit++) {
            if (((value + 1) & (1 << bit)) !== 0) dot(g,
              { x: (p.x + 0.25 + bit % 3 * 0.25) * unit, y: (p.y + 0.34 + Math.floor(bit / 3) * 0.3) * unit },
              unit * 0.08, ink.text)
          }
        })
      },
    }
  })
}
