import { clamp, dot, ink, play, SIZE } from './board'
import type { Campaign, Theme } from './board'

type Lanes = Theme & { lanes: number; waves: number; interval: number; speed: number; goal: number }

export function launch(game: Lanes | Campaign<Lanes>) {
  return play<Lanes>(game, (config, finish) => {
    type Falling = { lane: number; y: number; prize: boolean }
    const items: Falling[] = []
    const width = SIZE / config.lanes
    const x = (lane: number) => (lane + 0.5) * width
    const line = 310
    let lane = Math.floor(config.lanes / 2)
    let score = 0
    let wave = 0
    let next = 0
    return {
      goal: 'Лови жетоны и избегай красных препятствий',
      controls: ['left', 'right'],
      status: () => `Жетоны ${score}/${config.goal} · Волна ${wave}/${config.waves}`,
      move(move) { lane = clamp(lane + (move === 'left' ? -1 : 1), 0, config.lanes - 1) },
      press(p) { lane = Math.floor(p.x / width) },
      tick(seconds) {
        next -= seconds
        if (next <= 0 && wave < config.waves) {
          const prize = (wave * 2 + Math.floor(wave / config.lanes)) % config.lanes
          items.push({ lane: prize, y: 12, prize: true },
            { lane: (prize + 1 + wave % (config.lanes - 1)) % config.lanes, y: 12, prize: false })
          next += config.interval
          wave++
        }
        for (let i = items.length - 1; i >= 0; i--) {
          const item = items[i]
          item.y += config.speed * seconds
          if (item.lane === lane && Math.abs(line - item.y) < 19) {
            items.splice(i, 1)
            if (!item.prize) return finish('lose')
            score++
          } else if (item.y > SIZE + 12) items.splice(i, 1)
        }
        if (score >= config.goal) finish('win')
        else if (wave === config.waves && !items.length) finish('lose')
      },
      draw(g) {
        for (let i = 0; i < config.lanes; i++) g.fillStyle(ink.floor).fillRoundedRect(i * width + 3, 0, width - 6, SIZE, 8)
        g.lineStyle(2, 0x456182).lineBetween(3, line, SIZE - 3, line)
        dot(g, { x: x(lane), y: line }, 15, config.accent)
        for (const item of items) {
          const center = x(item.lane)
          if (item.prize) dot(g, { x: center, y: item.y }, 9, ink.gold)
          else g.fillStyle(ink.danger).fillRoundedRect(center - 12, item.y - 12, 24, 24, 4)
        }
      },
    }
  })
}
