import { arrows, direction, grid, ink, play, same, tile } from './board'
import type { Campaign, Point, Theme } from './board'

type Rooms = Theme & { rooms: string[][]; backtrack?: boolean }

// # wall, o collectible, S start, < previous room, > next room, E exit.
export function launch(game: Rooms | Campaign<Rooms>) {
  return play<Rooms>(game, (config, finish) => {
    const rooms = config.rooms.map(rows => rows.map(row => [...row]))
    const size = rooms[0].length
    const total = config.rooms.flat().join('').split('o').length - 1
    const find = (room: number, mark: string): Point => {
      const y = rooms[room].findIndex(row => row.includes(mark))
      return { x: rooms[room][y].indexOf(mark), y }
    }
    let room = 0
    let player = find(0, 'S')
    let coins = 0
    let note = ''
    return {
      goal: 'Собери монеты и дойди до выхода',
      controls: arrows,
      status: () => note || `Комната ${room + 1}/${rooms.length} · Монеты ${coins}/${total}`,
      move(move) {
        if (move === 'action') return
        const d = direction[move]
        const next = { x: player.x + d.x, y: player.y + d.y }
        const target = rooms[room][next.y]?.[next.x]
        note = ''
        if (!target || target === '#') return
        if (target === '>' && !config.backtrack && rooms[room].some(row => row.includes('o'))) {
          note = 'Сначала собери монеты в комнате'
          return
        }
        player = next
        if (target === 'o') {
          coins++
          rooms[room][next.y][next.x] = '.'
        }
        if (target === '>') player = find(++room, '<')
        if (target === '<') player = find(--room, '>')
        if (target === 'E') {
          if (coins === total) finish('win')
          else note = 'Для выхода нужны все монеты'
        }
      },
      draw(g) {
        grid(g, size)
        rooms[room].forEach((row, y) => row.forEach((mark, x) => {
          const p = { x, y }
          if (mark === '#') tile(g, p, size, ink.wall)
          if (mark === 'o') tile(g, p, size, ink.gold, 17)
          if (['<', '>', 'E'].includes(mark)) tile(g, p, size, 0x5076a1, 10)
          if (same(player, p)) tile(g, p, size, config.accent, 7)
        }))
      },
    }
  })
}
