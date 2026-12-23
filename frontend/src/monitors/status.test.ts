import { describe, expect, it } from 'vitest'
import { formatInterval, mapWithLimit } from './status.ts'

describe('formatInterval', () => {
  it('uses the largest whole unit', () => {
    expect(formatInterval(30)).toBe('30s')
    expect(formatInterval(90)).toBe('90s')
    expect(formatInterval(300)).toBe('5 min')
    expect(formatInterval(7200)).toBe('2 h')
  })
})

describe('mapWithLimit', () => {
  it('never runs more than the limit at once and keeps the order', async () => {
    let running = 0
    let mostAtOnce = 0
    const output = await mapWithLimit([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 3, async (n) => {
      running++
      mostAtOnce = Math.max(mostAtOnce, running)
      await new Promise((resolve) => setTimeout(resolve, 5))
      running--
      return n * 10
    })

    expect(mostAtOnce).toBe(3)
    expect(output).toEqual([10, 20, 30, 40, 50, 60, 70, 80, 90, 100])
  })

  it('handles an empty list', async () => {
    await expect(mapWithLimit([], 4, async (n: number) => n)).resolves.toEqual([])
  })
})
