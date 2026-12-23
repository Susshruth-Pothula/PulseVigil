import { describe, expect, it } from 'vitest'
import type { Incident, IncidentDetail, IncidentEvent } from '../api/incidents.ts'
import { markersFor, placeLabels, type Marker } from './incidentMarkers.ts'

const FROM = Date.parse('2026-11-28T11:00:00Z')
const TO = FROM + 100 * 60_000
const at = (minute: number) => new Date(FROM + minute * 60_000).toISOString()

function incident(id: number, started: number, resolved: number | null, overrides: Partial<Incident> = {}): Incident {
  return {
    id,
    monitorId: 7,
    monitorName: 'Shop',
    open: resolved === null,
    startedAt: at(started),
    resolvedAt: resolved === null ? null : at(resolved),
    downRegions: 2,
    requiredRegions: 2,
    cause: null,
    reopenCount: 0,
    lastReopenedAt: null,
    acknowledgedAt: null,
    acknowledgedBy: null,
    ...overrides,
  }
}

function history(of: Incident, events: [IncidentEvent['kind'], number][], overrides: Partial<IncidentDetail> = {}): IncidentDetail {
  return {
    incident: of,
    events: events.map(([kind, minute], i) => ({ id: i, kind, at: at(minute) })),
    eventsOmitted: 0,
    unrecordedReopens: 0,
    ...overrides,
  }
}

function drawn(incidents: Incident[], histories: IncidentDetail[] = []) {
  const { markers, complete } = markersFor(incidents, new Map(histories.map((h) => [h.incident.id, h])), FROM, TO)
  return { complete, markers: markers.map(({ kind, position }) => [kind, Math.round(position * 10_000) / 100]) }
}

describe('incident markers', () => {
  it('stand at the exact saved time, not at a column', () => {
    expect(drawn([incident(1, 33.33, 61.27)])).toEqual({
      complete: true,
      markers: [
        ['opened', 33.33],
        ['resolved', 61.27],
      ],
    })
  })

  it('are left out when the time is outside the window, never moved to its edge', () => {
    expect(drawn([incident(1, -5, 40)]).markers).toEqual([['resolved', 40]])
    expect(drawn([incident(1, -5, null)]).markers).toEqual([])
    expect(drawn([incident(1, -50, -5)]).markers).toEqual([])
    expect(drawn([incident(1, 101, null)]).markers).toEqual([])
    expect(drawn([incident(1, 0, 100)]).markers).toEqual([['resolved', 100]])
  })

  it('show every reopening and earlier recovery from the saved history', () => {
    const flapping = incident(1, 10, 80, { reopenCount: 2, lastReopenedAt: at(60) })
    const events: [IncidentEvent['kind'], number][] = [
      ['OPENED', 10],
      ['ACKNOWLEDGED', 12],
      ['RESOLVED', 20],
      ['REOPENED', 30],
      ['RESOLVED', 40],
      ['REOPENED', 60],
      ['RESOLVED', 80],
    ]
    expect(drawn([flapping], [history(flapping, events)])).toEqual({
      complete: true,
      markers: [
        ['opened', 10],
        ['resolved', 20],
        ['reopened', 30],
        ['resolved', 40],
        ['reopened', 60],
        ['resolved', 80],
      ],
    })
  })

  it('fall back to the times in the list and say so when the history is missing', () => {
    const reopened = incident(1, 10, null, { reopenCount: 2, lastReopenedAt: at(60) })
    expect(drawn([reopened])).toEqual({
      complete: false,
      markers: [
        ['opened', 10],
        ['reopened', 60],
      ],
    })
  })

  it('say so when the history itself has holes inside the window', () => {
    const reopened = incident(1, -10, null, { reopenCount: 1, lastReopenedAt: at(60) })
    const complete = (overrides: Partial<IncidentDetail>, first: number) =>
      drawn([reopened], [history(reopened, [['REOPENED', first]], overrides)]).complete

    expect(complete({ unrecordedReopens: 1 }, 60)).toBe(false)
    expect(complete({ eventsOmitted: 3 }, 60)).toBe(false)
    expect(complete({ eventsOmitted: 3 }, -5)).toBe(true)
  })

  it('draw the saved last reopening when the history does not have it', () => {
    const old = incident(1, 5, 90, { reopenCount: 1, lastReopenedAt: at(40) })
    const backfilled = history(old, [['OPENED', 5], ['RESOLVED', 90]], { unrecordedReopens: 1 })
    expect(drawn([old], [backfilled])).toEqual({
      complete: false,
      markers: [
        ['opened', 5],
        ['reopened', 40],
        ['resolved', 90],
      ],
    })

    const recorded = history(old, [['OPENED', 5], ['RESOLVED', 30], ['REOPENED', 40], ['RESOLVED', 90]])
    expect(drawn([old], [recorded]).markers.filter(([kind]) => kind === 'reopened')).toHaveLength(1)
  })

  it("don't warn when every missing time is before the window", () => {
    const old = incident(1, -500, 90, { reopenCount: 3, lastReopenedAt: at(-300) })
    const events: [IncidentEvent['kind'], number][] = [['OPENED', -500], ['RESOLVED', 90]]
    const expected = { complete: true, markers: [['resolved', 90]] }

    expect(drawn([old], [history(old, events, { unrecordedReopens: 3 })])).toEqual(expected)
    expect(drawn([old])).toEqual(expected)
    expect(drawn([{ ...old, lastReopenedAt: at(0) }], [history(old, events, { unrecordedReopens: 3 })]).complete).toBe(true)
    expect(drawn([{ ...old, lastReopenedAt: at(1) }], [history(old, events, { unrecordedReopens: 3 })]).complete).toBe(false)
  })

  it('say so when the list of incidents stops inside the window', () => {
    const ten = Array.from({ length: 10 }, (_, i) => incident(i, 90 - i * 5, 91 - i * 5))
    expect(drawn(ten).complete).toBe(false)
    expect(drawn([...ten.slice(0, 9), incident(99, -5, -4)]).complete).toBe(true)
    expect(drawn(ten.slice(0, 9)).complete).toBe(true)
  })
})

describe('marker labels', () => {
  const markers = (...positions: number[]): Marker[] =>
    positions.map((position, i) => ({ incidentId: i, kind: 'opened', at: at(0), position }))

  it('stack when they would overlap and give up when there is no room', () => {
    const widths = [100, 100, 100, 100]
    const levels = (...positions: number[]) =>
      placeLabels(markers(...positions), widths, 1000, 3).map((place) => place?.level ?? null)
    expect(levels(0.1, 0.12, 0.14, 0.16)).toEqual([0, 1, 2, null])
    expect(levels(0.1, 0.5)).toEqual([0, 0])
    expect(placeLabels(markers(0.5), [100], 80, 3)).toEqual([null])
  })

  it('start at their line and shift left only when they would run off the end', () => {
    expect(placeLabels(markers(0.5, 0.99), [100, 100], 1000, 3)).toEqual([
      { level: 0, left: 500 },
      { level: 0, left: 900 },
    ])
  })
})
