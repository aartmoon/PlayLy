import { expect, test, type Locator, type Page } from '@playwright/test'

test('collects five coins, wins, and can play again', async ({ page, hasTouch }) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  const score = page.getByLabel('Собрано монет')
  const victory = page.getByText('Все монеты собраны!')
  const restart = page.getByRole('button', { name: 'Заново' })
  const time = new Date('2026-01-01T00:00:00Z')

  await test.step('Open the built game and wait for the cat to land', async () => {
    // Keep animation frames and held input reproducible across machines.
    await page.clock.install({ time })
    await page.clock.pauseAt(new Date(time.getTime() + 60_000))
    await page.goto('/')
    await expect.poll(async () => {
      await page.clock.runFor(100)
      return score.textContent()
    }).toBe('0 / 5')
    await page.clock.runFor(300)
    await expect(page.locator('#game canvas')).toBeInViewport({ ratio: 1 })
    await expect(restart).toBeInViewport({ ratio: 1 })
    await expect(victory).toBeHidden()
  })

  const moveRight = hasTouch ? await touchMovement(page) : keyboardMovement(page)

  await test.step('Walk to the coin on the ground', async () => {
    await moveRight(175)
    await expect(score).toHaveText('1 / 5')
  })

  await test.step('Jump onto the next three platforms', async () => {
    await moveRight(380, true)
    await page.clock.runFor(650)
    await expect(score).toHaveText('2 / 5')

    await moveRight(815, true)
    await page.clock.runFor(300)
    await expect(score).toHaveText('3 / 5')

    await moveRight(830, true)
    await page.clock.runFor(300)
    await expect(score).toHaveText('4 / 5')
    await expect(victory).toBeHidden()
  })

  await test.step('Drop onto the last platform and win', async () => {
    await moveRight(515)
    await page.clock.runFor(450)
    await expect(score).toHaveText('5 / 5')
    await expect(victory).toBeVisible()
  })

  await test.step('Restart and collect the first coin again', async () => {
    if (hasTouch) {
      await restart.tap({ force: true })
    } else {
      await restart.click({ force: true })
    }
    await page.clock.runFor(350)
    await expect(score).toHaveText('0 / 5')
    await expect(victory).toBeHidden()
    await moveRight(175)
    await expect(score).toHaveText('1 / 5')
  })

  expect(errors).toEqual([])
})

function keyboardMovement(page: Page) {
  return async (duration: number, jump = false) => {
    await page.keyboard.down('ArrowRight')
    try {
      if (jump) await page.keyboard.press('Space')
      await page.clock.runFor(duration)
    } finally {
      await page.keyboard.up('ArrowRight')
    }
  }
}

async function touchMovement(page: Page) {
  const session = await page.context().newCDPSession(page)
  const right = page.getByRole('button', { name: 'Вправо' })
  const jumpButton = page.getByRole('button', { name: 'Прыжок' })
  await expect(right).toBeInViewport({ ratio: 1 })
  await expect(jumpButton).toBeInViewport({ ratio: 1 })

  return async (duration: number, jump = false) => {
    const touchPoints = [await buttonCenter(right, 0)]
    if (jump) touchPoints.push(await buttonCenter(jumpButton, 1))
    // Chromium sends actual held touches, so movement and jumping can overlap.
    await session.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints })
    try {
      await page.clock.runFor(duration)
    } finally {
      await session.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    }
  }
}

async function buttonCenter(button: Locator, id: number) {
  const bounds = await button.boundingBox()
  if (!bounds) throw new Error('The game control is not visible.')
  return { id, x: bounds.x + bounds.width / 2, y: bounds.y + bounds.height / 2 }
}
