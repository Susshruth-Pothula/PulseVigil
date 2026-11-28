import { isAbortError } from '../api/client.ts'
import { listMonitors, recentResults } from '../api/monitors.ts'
import { mapWithLimit, type MonitorView } from './status.ts'

// at most this many results requests at the same time
export const MAX_PARALLEL_REQUESTS = 4

// Loads every monitor with its recent results. If one monitor's results fail, that monitor
// is kept with results = null (shown as Unknown) instead of failing the whole page.
export async function loadMonitorViews(signal?: AbortSignal): Promise<MonitorView[]> {
  const monitors = await listMonitors(signal)
  return mapWithLimit(monitors, MAX_PARALLEL_REQUESTS, async (monitor) => {
    try {
      return { monitor, results: await recentResults(monitor.id, signal) }
    } catch (error) {
      if (isAbortError(error)) throw error
      return { monitor, results: null }
    }
  })
}
