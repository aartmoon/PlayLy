import type Phaser from 'phaser'
import { arrows, ink, play, point, shuffled, SIZE, tile } from './board'
import type { Campaign, Theme } from './board'

type Merge = Theme & { size: number; target: number; moves: number; spawnFour?: boolean }

const segments = [
  [1, 0, 5, 0], [6, 1, 6, 4], [6, 6, 6, 9], [1, 10, 5, 10],
  [0, 6, 0, 9], [0, 1, 0, 4], [1, 5, 5, 5],
]
const digits = ['012345', '12', '01643', '01236', '5612', '05623', '056423', '012', '0123456', '012356']

function drawNumber(g: Phaser.GameObjects.Graphics, x: number, y: number, value: number, unit: number): void {
  const number = String(value)
  const scale = unit / (number.length * 9 + 7)
  const left = x + (unit - (number.length * 9 - 3) * scale) / 2
  const top = y + (unit - 10 * scale) / 2
  g.lineStyle(Math.max(2, scale * 0.8), ink.floor)
  for (let i = 0; i < number.length; i++) {
    const offset = left + i * 9 * scale
    for (const segment of digits[Number(number[i])]) {
      const [x0, y0, x1, y1] = segments[Number(segment)]
      g.lineBetween(offset + x0 * scale, top + y0 * scale, offset + x1 * scale, top + y1 * scale)
    }
  }
}

export function launch(game: Merge | Campaign<Merge>) {
  return play<Merge>(game, (config, finish) => {
    const { size } = config
    const board = Array<number>(size * size).fill(0)
    let turns = 0
    let peak = 2
    const spawn = () => {
      const open = shuffled(board.flatMap((value, index) => value === 0 ? [index] : []))
      if (open.length) board[open[0]] = config.spawnFour && turns % 3 === 2 ? 4 : 2
    }
    const canMove = () => board.some((value, i) => value === 0
      || (i % size < size - 1 && board[i + 1] === value)
      || (i + size < board.length && board[i + size] === value))
    spawn()
    spawn()
    return {
      goal: `Сдвигай одинаковые плитки, чтобы получить ${config.target}`,
      controls: arrows,
      status: () => `Максимум ${peak} · Ходы ${turns}/${config.moves}`,
      move(move) {
        if (move === 'action') return
        const before = board.join(',')
        const vertical = move === 'up' || move === 'down'
        for (let line = 0; line < size; line++) {
          const indexes = Array.from({ length: size }, (_, offset) => vertical ? offset * size + line : line * size + offset)
          if (move === 'right' || move === 'down') indexes.reverse()
          const values = indexes.map(i => board[i]).filter(Boolean)
          const merged: number[] = []
          for (let i = 0; i < values.length; i++) {
            const value = values[i]
            if (value === values[i + 1]) {
              merged.push(value * 2)
              peak = Math.max(peak, value * 2)
              i++
            } else merged.push(value)
          }
          indexes.forEach((index, i) => { board[index] = merged[i] ?? 0 })
        }
        if (board.join(',') === before) return
        turns++
        if (peak >= config.target) return finish('win')
        spawn()
        if (turns === config.moves || !canMove()) finish('lose')
      },
      draw(g) {
        board.forEach((value, index) => {
          const p = point(index, size)
          tile(g, p, size, value ? config.accent : ink.floor)
          const unit = SIZE / size
          if (value) drawNumber(g, p.x * unit, p.y * unit, value, unit)
        })
      },
    }
  })
}
