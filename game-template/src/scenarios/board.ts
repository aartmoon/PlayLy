import Phaser from 'phaser'
import { createGame, hud, loadCheckpoint, renderDensity, saveCheckpoint, touchButton } from '../playly'

export const SIZE = 360
export const ink = { floor: 0x142438, wall: 0x334c61, text: 0xf0f5ff, gold: 0xffcb70, danger: 0xff7183 }
export type Move = 'left' | 'right' | 'up' | 'down' | 'action'
export type Point = { x: number; y: number }
export type Outcome = 'win' | 'lose'
export type Theme = { title: string; accent: number }
export type Campaign<T extends Theme> = Theme & { levels: T[]; saveId?: string }
export type Level = {
  goal: string
  controls?: Move[]
  status(): string
  draw(g: Phaser.GameObjects.Graphics): void
  press?(point: Point): void
  move?(move: Move): void
  tick?(seconds: number): void
}

export const direction: Record<Exclude<Move, 'action'>, Point> = {
  left: { x: -1, y: 0 }, right: { x: 1, y: 0 }, up: { x: 0, y: -1 }, down: { x: 0, y: 1 },
}
export const arrows = Object.keys(direction) as Exclude<Move, 'action'>[]
export const same = (a: Point, b: Point) => a.x === b.x && a.y === b.y
export const cell = (point: Point, size: number) => point.y * size + point.x
export const point = (index: number, size: number): Point => ({ x: index % size, y: Math.floor(index / size) })
export const inside = (p: Point, size: number) => p.x >= 0 && p.y >= 0 && p.x < size && p.y < size
export const boardCell = (p: Point, size: number) => ({
  x: Math.floor(p.x * size / SIZE), y: Math.floor(p.y * size / SIZE),
})
export const shuffled = <T>(items: T[]): T[] => Phaser.Utils.Array.Shuffle([...items])
export const clamp = Phaser.Math.Clamp

export function tile(g: Phaser.GameObjects.Graphics, p: Point, size: number, color: number, padding = 3): void {
  const unit = SIZE / size
  g.fillStyle(color).fillRoundedRect(p.x * unit + padding, p.y * unit + padding,
    unit - padding * 2, unit - padding * 2, 6)
}

export function dot(g: Phaser.GameObjects.Graphics, p: Point, radius: number, color: number): void {
  g.fillStyle(color).fillCircle(p.x, p.y, radius)
}

export function grid(g: Phaser.GameObjects.Graphics, size: number): void {
  for (let i = 0; i < size * size; i++) tile(g, point(i, size), size, ink.floor)
}

const labels: Record<Move, string> = { left: '←', right: '→', up: '↑', down: '↓', action: 'Прыжок' }
const keys: Record<string, Move> = {
  ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down', Space: 'action',
}

export async function play<T extends Theme>(
  config: T | Campaign<T>, setup: (level: T, finish: (outcome: Outcome) => void) => Level,
): Promise<Phaser.Game> {
  const density = renderDensity()
  const campaign = 'levels' in config ? config : undefined
  const levels = campaign ? campaign.levels : [config as T]
  if (!levels.length || levels.length > 9999) throw new RangeError('Provide between 1 and 9999 levels')
  const slot = campaign?.saveId
  const completed = campaign ? Math.min(await loadCheckpoint(slot), levels.length) : 0

  class Scenario extends Phaser.Scene {
    private frame!: Phaser.GameObjects.Graphics
    private title!: Phaser.GameObjects.Text
    private goal!: Phaser.GameObjects.Text
    private status!: Phaser.GameObjects.Text
    private result!: Phaser.GameObjects.Text
    private restart!: Phaser.GameObjects.Container
    private buttons: Phaser.GameObjects.Container[] = []
    private level!: Level
    private outcome?: Outcome
    private current = Math.min(completed, levels.length - 1)
    private saved = completed
    private saving = false
    private started = false
    private origin = { x: 0, y: 0 }
    private zoom = 1

    create(): void {
      this.cameras.main.setOrigin(0, 0).setZoom(density)
      this.frame = this.add.graphics()
      this.title = hud(this, config.title).setOrigin(0.5).setFontStyle('bold')
      this.goal = hud(this, '').setOrigin(0.5).setFontSize(14)
      this.status = hud(this, '').setOrigin(0.5).setFontSize(15).setColor('#a9c5e0')
      this.result = hud(this, '').setOrigin(0.5).setDepth(12)
        .setBackgroundColor('#192b43').setPadding(16, 8)
      this.restart = touchButton(this, '↻', () => { if (!this.saving) this.reset() }).setSize(48, 48)
      this.restart.getAt<Phaser.GameObjects.Rectangle>(0).setSize(48, 48)
      this.reset()
      if (this.saved === levels.length) void this.finish('win')
      this.scale.on('resize', this.layout, this)
      this.input.on('pointerdown', this.press, this)
      this.input.keyboard?.on('keydown', this.key, this)
      this.events.once('shutdown', () => {
        this.scale.off('resize', this.layout, this)
        this.input.off('pointerdown', this.press, this)
        this.input.keyboard?.off('keydown', this.key, this)
      })
    }

    private reset(): void {
      this.started = false
      this.outcome = undefined
      this.result.setVisible(false)
      this.level = setup(levels[this.current], outcome => { void this.finish(outcome) })
      this.title.setText(campaign ? `${this.current + 1}/${levels.length} · ${config.title}` : config.title)
      for (const button of this.buttons) button.destroy()
      this.buttons = (this.level.controls ?? []).map(move => touchButton(this, labels[move], () => this.move(move)))
      this.goal.setText(this.level.goal)
      this.layout()
      this.renderBoard()
    }

    private async finish(outcome: Outcome): Promise<void> {
      this.outcome = outcome
      if (outcome === 'win' && campaign) {
        const completed = this.current + 1
        let saved = true
        if (completed > this.saved) {
          this.saving = true
          this.result.setText('Сохранение…').setVisible(true)
          saved = await saveCheckpoint(completed, slot)
          this.saving = false
          if (!this.sys.isActive()) return
          if (saved) this.saved = completed
        }
        const message = completed < levels.length ? 'Уровень пройден · Дальше →' : 'Все уровни пройдены · Сначала ↻'
        this.result.setText(saved ? message : `${message}\nЧекпоинт не сохранился`)
      } else {
        this.result.setText(outcome === 'win' ? 'Победа!  ↻ Сыграть ещё' : 'Попробуй ещё раз  ↻')
      }
      this.result.setVisible(true)
    }

    private async continue(): Promise<void> {
      if (this.saving) return
      if (this.outcome === 'win' && campaign) {
        if (this.current + 1 < levels.length) this.current++
        else {
          this.saving = true
          const cleared = await saveCheckpoint(0, slot)
          this.saving = false
          if (!this.sys.isActive()) return
          if (!cleared && this.saved > 0) {
            this.result.setText('Сохранение не сброшено · Повтори ↻')
            return
          }
          this.current = 0
          this.saved = 0
        }
      }
      this.reset()
    }

    private layout(): void {
      const width = this.scale.width / density
      const height = this.scale.height / density
      this.zoom = Math.max(0.1, Math.min((width - 24) / SIZE, (height - 160) / SIZE, 1.65))
      const span = SIZE * this.zoom
      this.origin = { x: (width - span) / 2, y: 86 + Math.max(0, (height - 160 - span) / 2) }
      this.frame.setPosition(this.origin.x, this.origin.y).setScale(this.zoom)
      this.title.setPosition(width / 2 - 20, 20).setWordWrapWidth(Math.max(width - 84, 100))
      this.goal.setPosition(width / 2, 47).setWordWrapWidth(Math.max(width - 34, 100))
      this.status.setPosition(width / 2, 70)
      this.result.setPosition(width / 2, this.origin.y + span / 2).setFontSize(width < 380 ? 14 : 17)
        .setWordWrapWidth(Math.max(width - 72, 100))
      const row = this.origin.y + span + 33
      this.buttons.forEach((button, index) => {
        button.setPosition(width / 2 + (index - (this.buttons.length - 1) / 2) * 62, row)
      })
      this.restart.setPosition(width - 31, 25)
    }

    private press(pointer: Phaser.Input.Pointer): void {
      const world = this.cameras.main.getWorldPoint(pointer.x, pointer.y)
      const p = { x: (world.x - this.origin.x) / this.zoom, y: (world.y - this.origin.y) / this.zoom }
      if (!inside(p, SIZE)) return
      if (this.outcome) {
        void this.continue()
        return
      }
      this.started = true
      this.level.press?.(p)
    }

    private key(event: KeyboardEvent): void {
      if (this.saving) return
      if (event.code === 'KeyR') this.reset()
      if (event.code === 'Enter' && this.outcome) void this.continue()
      const move = keys[event.code]
      if (move && this.level.controls?.includes(move)) {
        event.preventDefault()
        this.move(move)
      }
    }

    private move(move: Move): void {
      if (this.outcome) return
      this.started = true
      this.level.move?.(move)
    }

    update(_time: number, delta: number): void {
      if (this.started && !this.outcome) this.level.tick?.(Math.min(delta, 50) / 1000)
      this.renderBoard()
    }

    private renderBoard(): void {
      const status = this.level.status()
      if (this.status.text !== status) this.status.setText(status)
      this.frame.clear().fillStyle(0x0d1828).fillRoundedRect(0, 0, SIZE, SIZE, 12)
      this.level.draw(this.frame)
    }
  }

  return createGame({ backgroundColor: '#0a1422', input: { activePointers: 2 }, scene: Scenario }, density)
}
