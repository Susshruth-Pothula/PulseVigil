import { isAbortError } from '../api/client.ts'
import { getIncident, type Incident, type IncidentDetail } from '../api/incidents.ts'
import type { Monitor, RegionCheckResult } from '../api/monitors.ts'
import { overlaps, type Histories } from './incidentMarkers.ts'
import { MAX_PARALLEL_REQUESTS } from './loadMonitors.ts'
import { DETAIL_COLUMNS } from './regionLanes.ts'
import { mapWithLimit } from './status.ts'

export type KnownHistories = Map<number, { version: string; detail: IncidentDetail }>

const SPARE_COLUMNS = 4

function versionOf({ reopenCount, resolvedAt }: Incident): string {
  return `${reopenCount} ${resolvedAt}`
}

export async function loadHistories(
  incidents: Incident[],
  monitor: Monitor,
  results: RegionCheckResult[],
  known: KnownHistories,
  signal: AbortSignal,
): Promise<Histories> {
  const newest = results.length > 0 ? Date.parse(results[0].checkedAt) : Date.now()
  const from = newest - (DETAIL_COLUMNS + SPARE_COLUMNS) * monitor.intervalSeconds * 1000
  const wanted = incidents.filter((incident) => incident.reopenCount > 0 && overlaps(incident, from))
  const loaded = await mapWithLimit(wanted, MAX_PARALLEL_REQUESTS, async (incident) => {
    const cached = known.get(incident.id)
    if (cached?.version === versionOf(incident)) return [incident.id, cached.detail] as const
    try {
      const detail = await getIncident(incident.id, signal)
      known.set(incident.id, { version: versionOf(incident), detail })
      return [incident.id, detail] as const
    } catch (error) {
      if (isAbortError(error)) throw error
      return [incident.id, null] as const
    }
  })
  return new Map(loaded)
}
