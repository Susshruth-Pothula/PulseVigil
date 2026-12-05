import { describe, expect, it } from 'vitest'
import type { UptimeRow } from '../api/uptime.ts'
import { budgetPercent, formatUptime, overallUptime, rowUptime } from './uptime.ts'

function row(checks: number, upChecks: number): UptimeRow {
  return { monitorId: 1, name: 'x', uptime: null, checks, upChecks }
}

describe('formatUptime', () => {
  it('shows the value as it came, without trailing zeros', () => {
    expect(formatUptime(99.95)).toBe('99.95%')
    expect(formatUptime(100)).toBe('100%')
    expect(formatUptime(0)).toBe('0%')
  })

  // JSON 99.999 must never become 100%: a check failed
  it('never rounds', () => {
    expect(formatUptime(JSON.parse('99.999'))).toBe('99.999%')
    expect(formatUptime(JSON.parse('99.950'))).toBe('99.95%')
    expect(formatUptime(JSON.parse('66.666'))).toBe('66.666%')
  })
})

describe('overallUptime', () => {
  it('counts every check once, not an average of the monitors', () => {
    // 100% of 1 check and 50% of 1000 checks: 501 of 1001, not the 75% an average would give
    expect(overallUptime([row(1, 1), row(1000, 500)])).toBe(50.049)
  })

  it('rounds down, so a failure never shows as 100%', () => {
    expect(overallUptime([row(1_000_000, 999_999)])).toBe(99.999)
    expect(overallUptime([row(3, 2)])).toBe(66.666)
    expect(overallUptime([row(10, 10), row(5, 5)])).toBe(100)
  })

  it('has no value without any checks', () => {
    expect(overallUptime([])).toBeNull()
    expect(overallUptime([row(0, 0), row(0, 0)])).toBeNull()
  })

  // the expected value worked out with whole numbers only, written as text the way the backend sends it
  function exact(checks: bigint, upChecks: bigint): string {
    const thousandths = (upChecks * 100_000n) / checks
    return `${thousandths / 1000n}.${String(thousandths % 1000n).padStart(3, '0')}`
  }

  it('matches whole-number arithmetic exactly, also for very large counts', () => {
    // 90 days of 100 monitors checked every minute from 3 regions is about 39 million checks
    const counts = [1, 2, 3, 7, 999, 1000, 1001, 999_999, 1_000_000, 38_880_000, 2 ** 40, Number.MAX_SAFE_INTEGER]
    for (const checks of counts) {
      const ups = [0, 1, checks - 1, checks, Math.floor(checks / 3), Math.floor(checks * 0.999)]
      for (const up of ups.filter((value) => value >= 0 && value <= checks)) {
        const expected = exact(BigInt(checks), BigInt(up))
        expect(overallUptime([row(checks, up)]), `${up} of ${checks}`).toBe(Number(expected))
        expect(formatUptime(overallUptime([row(checks, up)])!)).toBe(`${Number(expected)}%`)
      }
    }
  })

  it("adds up counts beyond JavaScript's safe whole numbers without losing any", () => {
    const big = Number.MAX_SAFE_INTEGER
    // together 2 * MAX_SAFE_INTEGER checks, one of them down
    expect(overallUptime([row(big, big), row(big, big - 1)])).toBe(Number(exact(2n * BigInt(big), 2n * BigInt(big) - 1n)))
  })

  it('gives no number instead of NaN when a count is missing or malformed', () => {
    const malformed = [
      { checks: undefined, upChecks: 1 },
      { checks: 10, upChecks: null },
      { checks: Number.NaN, upChecks: 1 },
      { checks: 10, upChecks: -1 },
      { checks: 10.5, upChecks: 1 },
      { checks: '10', upChecks: 1 },
      { checks: 10, upChecks: 11 },
      { checks: Number.POSITIVE_INFINITY, upChecks: 1 },
    ]
    for (const counts of malformed) {
      const bad = { ...row(0, 0), ...counts } as unknown as UptimeRow
      expect(overallUptime([row(10, 10), bad]), JSON.stringify(counts)).toBeUndefined()
    }
  })
})

describe('rowUptime', () => {
  it('passes the value through, and null for no checks or a monitor not in the list yet', () => {
    expect(rowUptime({ ...row(10, 9), uptime: 90 })).toBe(90)
    expect(rowUptime({ ...row(0, 0), uptime: null })).toBeNull()
    expect(rowUptime(undefined)).toBeNull()
  })

  it('gives no number for a value that is not one', () => {
    for (const uptime of [Number.NaN, undefined, '99.9', Number.POSITIVE_INFINITY]) {
      expect(rowUptime({ ...row(10, 9), uptime } as unknown as UptimeRow)).toBeUndefined()
    }
  })
})

describe('budgetPercent', () => {
  it('turns the fraction into a percentage, negatives included', () => {
    expect(budgetPercent(0.5)).toBe(50)
    expect(budgetPercent(0.1235)).toBe(12.35)
    expect(budgetPercent(0)).toBe(0)
    expect(budgetPercent(-1)).toBe(-100)
    expect(budgetPercent(-0.0005)).toBe(-0.05)
  })
})
