import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
import { readFileSync } from 'node:fs'

const catalog: Record<string, { scenarios: { id: string }[] }> = JSON.parse(
  readFileSync(new URL('../src/scenarios/catalog.json', import.meta.url), 'utf8'),
)
const scenarios = Object.values(catalog).flatMap(family => family.scenarios.map(({ id }) => id))
const saveSlot = 'little-lights'

test('all 50 scenarios render and accept touch in the full viewport', async ({ page }, testInfo) => {
  test.skip(testInfo.project.name === 'desktop', 'The scenario smoke runs in both touch viewports')
  test.setTimeout(120_000)
  const errors: string[] = []
  page.on('pageerror', error => errors.push(error.message))
  await page.goto('/scenarios.html')
  await expect(page.getByRole('link')).toHaveCount(50)
  for (const id of scenarios) {
    await test.step(id, async () => {
      await page.goto(`/scenarios.html?id=${id}`)
      const canvas = page.locator('#game canvas')
      await expect(canvas).toBeVisible()
      const viewport = page.viewportSize()!
      expect(await canvas.boundingBox()).toEqual({ x: 0, y: 0, ...viewport })
      const backing = await canvas.evaluate((element: HTMLCanvasElement) => ({
        width: element.width, height: element.height,
      }))
      expect(backing).toEqual({ width: viewport.width * 2, height: viewport.height * 2 })
      await page.touchscreen.tap(viewport.width / 2, viewport.height / 2)
      expect(errors).toEqual([])
    })
  }
})

test('keeps the high-density canvas and touch targets aligned on rotation', async ({ page }, testInfo) => {
  test.skip(testInfo.project.name !== 'touch-portrait', 'Starts in portrait and rotates to landscape')
  await page.goto('/scenarios.html?id=little-lights')
  const canvas = page.locator('#game canvas')
  await expect(canvas).toBeVisible()

  const portrait = page.viewportSize()!
  const rotated = { width: portrait.height, height: portrait.width }
  await page.setViewportSize(rotated)
  await expect.poll(() => canvas.evaluate((element: HTMLCanvasElement) => [element.width, element.height]))
    .toEqual([rotated.width * 2, rotated.height * 2])
  expect(await canvas.boundingBox()).toEqual({ x: 0, y: 0, ...rotated })

  await tapCells(page, 3, [1, 4, 8])
  await expect.poll(() => checkpoint(page)).toBe(1)
})

test('campaign unlocks, restores, retries and starts over', async ({ page }, testInfo) => {
  test.skip(testInfo.project.name === 'desktop', 'Uses touch input')
  await page.goto('/scenarios.html?id=little-lights')
  await expect(page.locator('#game canvas')).toBeVisible()
  await tapCells(page, 3, [1, 4, 8])
  await expect.poll(() => checkpoint(page)).toBe(1)

  await page.reload()
  await expect(page.locator('#game canvas')).toBeVisible()
  await tapCells(page, 4, Array.from({ length: 9 }, () => 0))
  expect(await checkpoint(page)).toBe(1)

  const viewport = page.viewportSize()!
  await page.touchscreen.tap(viewport.width - 31, 25)
  await tapCells(page, 4, [0, 5, 7, 10, 14])
  await expect.poll(() => checkpoint(page)).toBe(2)

  await tapCells(page, 4, [5]) // Continue from the completion overlay.
  await tapCells(page, 4, [1, 5, 8, 11, 14])
  await expect.poll(() => checkpoint(page)).toBe(3)

  await page.reload()
  await expect(page.locator('#game canvas')).toBeVisible()
  await tapCells(page, 4, [5])
  await expect.poll(() => checkpoint(page)).toBeNull()
})

test('collects all coins across rooms and unlocks the next level', async ({ page }, testInfo) => {
  test.skip(testInfo.project.name !== 'touch-portrait', 'One touch viewport is sufficient for the room layout')
  await page.goto('/scenarios.html?id=coin-rooms')
  await expect(page.locator('#game canvas')).toBeVisible()
  const { width, height } = page.viewportSize()!
  const span = Math.min(width - 24, height - 160, 360 * 1.65)
  const top = 86 + Math.max(0, (height - 160 - span) / 2)
  const buttons = 'LRUD'
  const route = 'RRRLLLDDDRDDRRRR' + 'RRDDDDDRRR'
  for (const move of route) {
    await page.touchscreen.tap(width / 2 + (buttons.indexOf(move) - 1.5) * 62, top + span + 33)
  }
  await expect.poll(() => checkpoint(page, 'coin-rooms')).toBe(1)
})

function checkpoint(page: Page, slot = saveSlot): Promise<number | null> {
  return page.evaluate(slot => new Promise<number | null>((resolve, reject) => {
    const database = indexedDB.open('playly-checkpoints')
    database.onerror = () => reject(database.error)
    database.onsuccess = () => {
      const connection = database.result
      const request = connection.transaction('levels').objectStore('levels').get(slot)
      request.onerror = () => reject(request.error)
      request.onsuccess = () => resolve(request.result ?? null)
      connection.close()
    }
  }), slot)
}

async function tapCells(page: Page, cells: number, indexes: number[]) {
  const { width, height } = page.viewportSize()!
  const span = Math.min(width - 24, height - 160, 360 * 1.65)
  const left = (width - span) / 2
  const top = 86 + Math.max(0, (height - 160 - span) / 2)
  const unit = span / cells
  for (const index of indexes) {
    await page.touchscreen.tap(left + (index % cells + 0.5) * unit, top + (Math.floor(index / cells) + 0.5) * unit)
  }
}
