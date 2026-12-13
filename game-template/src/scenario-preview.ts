import catalog from './scenarios/catalog.json'
import type { Theme } from './scenarios/board'
import { launch as rooms } from './scenarios/rooms'
import { launch as platformer } from './scenarios/platformer'
import { launch as runner } from './scenarios/runner'
import { launch as lanes } from './scenarios/lanes'
import { launch as targets } from './scenarios/targets'
import { launch as memory } from './scenarios/memory'
import { launch as lights } from './scenarios/lights'
import { launch as snake } from './scenarios/snake'
import { launch as breakout } from './scenarios/breakout'
import { launch as merge } from './scenarios/merge'

function group<T extends Theme>(scenarios: { id: string; config: T }[], launch: (config: T) => unknown) {
  return scenarios.map(({ id, config }) => ({ id, title: config.title, play: () => launch(config) }))
}

const scenarios = [
  ...group(catalog.rooms.scenarios, rooms),
  ...group(catalog.platformer.scenarios, platformer),
  ...group(catalog.runner.scenarios, runner),
  ...group(catalog.lanes.scenarios, lanes),
  ...group(catalog.targets.scenarios, targets),
  ...group(catalog.memory.scenarios, memory),
  ...group(catalog.lights.scenarios, lights),
  ...group(catalog.snake.scenarios, snake),
  ...group(catalog.breakout.scenarios, breakout),
  ...group(catalog.merge.scenarios, merge),
]

const selected = new URLSearchParams(location.search).get('id')
const scenario = scenarios.find(({ id }) => id === selected)
if (scenario) {
  document.title = scenario.title
  document.querySelector<HTMLElement>('#game')!.hidden = false
  scenario.play()
} else {
  const links = document.querySelector('#catalog ul')!
  for (const { id, title } of scenarios) {
    const item = document.createElement('li')
    const link = document.createElement('a')
    link.href = `?id=${id}`
    link.textContent = title
    item.append(link)
    links.append(item)
  }
  document.querySelector<HTMLElement>('#catalog')!.hidden = false
}
