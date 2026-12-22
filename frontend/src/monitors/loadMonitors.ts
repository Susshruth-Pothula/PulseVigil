import { isAbortError } from '../api/client.ts'
import { listMonitors, regionResults, type Monitor, type RegionCheckResult } from '../api/monitors.ts'
import { mapWithLimit } from './status.ts'

export const MAX_PARALLEL_REQUESTS = 4

export type MonitorRowData = { monitor: Monitor; results: RegionCheckResult[] | null }

export async function loadMonitorRows(limit: number, signal?: AbortSignal): Promise<MonitorRowData[]> {
  const monitors = await listMonitors(signal)
  return mapWithLimit(monitors, MAX_PARALLEL_REQUESTS, async (monitor) => {
    try {
      return { monitor, results: await regionResults(monitor.id, limit, signal) }
    } catch (error) {
      if (isAbortError(error)) throw error
      return { monitor, results: null }
    }
  })
}
