import type { CheckResult } from '../api/monitors.ts'
import type { Cell, Column, MajorityCell } from './regionLanes.ts'

function clock(time: number | string): string {
  return new Date(time).toLocaleTimeString()
}

export function outcome(result: CheckResult): string {
  if (result.status === 'UP') return `up in ${result.responseTimeMs} ms`
  return `down${result.error ? `, ${result.error}` : result.statusCode ? `, HTTP ${result.statusCode}` : ''}`
}

export function cellText({ checks, failed, last, state }: Cell, column: Column): string {
  if (checks.length === 1) return `${clock(checks[0].checkedAt)}: ${outcome(checks[0])}`
  const span = `${clock(column.from)} to ${clock(column.to)}`
  if (checks.length > 1) return `${span}: ${failed} of ${checks.length} checks failed`
  if (last && state !== 'none') return `${span}: no check, ${clock(last.checkedAt)} still counts (${outcome(last)})`
  return `${span}: ${column.loaded ? 'no result' : 'older results not loaded'}`
}

export function majorityText({ state, up, down, loaded }: MajorityCell, column: Column, regions: number): string {
  if (state === 'none' && !loaded) return `Majority at ${clock(column.to)}: older results not loaded`
  const verdict = state === 'none' ? 'no majority' : state
  return `Majority at ${clock(column.to)}: ${verdict}, ${up} up and ${down} down of ${regions}`
}
