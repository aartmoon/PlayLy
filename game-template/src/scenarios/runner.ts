import { dot, ink, play, SIZE } from './board'
import type { Campaign, Theme } from './board'

type Runner = Theme & { obstacles: number[]; speed: number; jump: number }
const GROUND = 290
const PLAYER_X = 70

export function launch(game: Runner | Campaign<Runner>) {
  return play<Runner>(game, (config, finish) => {
    let travelled = 0
    let y = GROUND - 10
    let velocity = 0
    const obstacles = config.obstacles.map((distance, index) => ({ distance, height: 22 + index % 3 * 7 }))
    const finishLine = config.obstacles[config.obstacles.length - 1] + 150
    const screenX = (distance: number) => PLAYER_X + distance - travelled
    const jump = () => {
      if (y === GROUND - 10) velocity = -config.jump
    }
    return {
      goal: 'Перепрыгни препятствия и добеги до финиша',
      controls: ['action'],
      status: () => `Маршрут ${Math.min(100, Math.floor(travelled * 100 / finishLine))}%`,
      move: jump,
      press: jump,
      tick(seconds) {
        travelled += config.speed * seconds
        velocity += 650 * seconds
        y = Math.min(GROUND - 10, y + velocity * seconds)
        if (obstacles.some(p => Math.abs(screenX(p.distance) - PLAYER_X) < 18 && y + 9 > GROUND - p.height)) {
          finish('lose')
        } else if (travelled >= finishLine) finish('win')
      },
      draw(g) {
        g.fillStyle(ink.wall).fillRect(0, GROUND, SIZE, 6)
        for (const p of obstacles) {
          const x = screenX(p.distance)
          if (x >= 9 && x <= SIZE - 9) g.fillStyle(ink.danger).fillRoundedRect(x - 9, GROUND - p.height, 18, p.height, 4)
        }
        const x = screenX(finishLine)
        if (x <= SIZE - 10) g.fillStyle(0x83ef9a).fillRect(x, GROUND - 82, 6, 82)
        dot(g, { x: PLAYER_X, y }, 10, config.accent)
      },
    }
  })
}
