import { useEffect, useRef, useState } from 'react'
import { isAbortError } from '../api/client.ts'
import { listIncidents, OPEN_COUNT_LIMIT } from '../api/incidents.ts'
import { recentResults } from '../api/monitors.ts'
import { listUptime, type AllUptime } from '../api/uptime.ts'
import { useAuth } from '../auth/context.ts'
import { useLiveMessages } from '../live/context.ts'
import { MIN_RELOAD_GAP_MS, useRefreshLoop } from '../live/useRefreshLoop.ts'
import { loadMonitorViews, MAX_PARALLEL_REQUESTS } from '../monitors/loadMonitors.ts'
import { MonitorRow } from '../monitors/MonitorRow.tsx'
import { countByStatus, mapWithLimit, type MonitorView } from '../monitors/status.ts'
import { StatusSummary } from '../monitors/StatusSummary.tsx'
import { overallUptime, rowUptime } from '../monitors/uptime.ts'

export { REFRESH_MS } from '../live/useRefreshLoop.ts'

export function MonitorsPage() {
  const { user } = useAuth()
  const isAdmin = user?.roles.includes('ADMIN') ?? false

  const [views, setViews] = useState<MonitorView[] | null>(null)
  const [openIncidents, setOpenIncidents] = useState<number | null>(null)
  // null when it couldn't be loaded
  const [uptime, setUptime] = useState<AllUptime | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  // When each monitor's shown results were requested. A full load that started earlier than a
  // single monitor's refresh must not put older results back over the newer ones.
  const resultsRequestedAt = useRef(new Map<number, number>())

  const reload = useRefreshLoop(
    async (signal) => {
      const startedAt = performance.now()
      try {
        const [loaded, open, loadedUptime] = await Promise.all([
          loadMonitorViews(signal),
          // the count and uptime are extra: if they fail, the monitors still show
          listIncidents('open', OPEN_COUNT_LIMIT, signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
          listUptime(signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
        ])
        if (signal.aborted) return
        setViews((previous) => {
          const shown = new Map(previous?.map((view) => [view.monitor.id, view]) ?? [])
          return loaded.map((view) => {
            const newer = (resultsRequestedAt.current.get(view.monitor.id) ?? -1) > startedAt
            const current = shown.get(view.monitor.id)
            return newer && current ? { monitor: view.monitor, results: current.results } : view
          })
        })
        for (const view of loaded) {
          if ((resultsRequestedAt.current.get(view.monitor.id) ?? -1) < startedAt) {
            resultsRequestedAt.current.set(view.monitor.id, startedAt)
          }
        }
        setOpenIncidents(open === null ? null : open.length)
        setUptime(loadedUptime)
        setError(null)
      } catch (err) {
        if (signal.aborted || isAbortError(err)) return
        setError(err instanceof Error ? err.message : 'Something went wrong.')
      }
    },
    [attempt],
  )

  // A new check result only changes that monitor's row, so only its results are fetched again.
  // Results that arrive close together are fetched in one go, at most once per MIN_RELOAD_GAP_MS.
  const dirty = useRef(new Set<number>())
  const resultsTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const unmounted = useRef(new AbortController())

  useEffect(() => {
    const controller = new AbortController()
    const waiting = dirty.current
    unmounted.current = controller
    return () => {
      controller.abort()
      clearTimeout(resultsTimer.current)
      resultsTimer.current = undefined
      waiting.clear()
    }
  }, [])

  async function refreshResults() {
    resultsTimer.current = undefined
    const ids = [...dirty.current]
    dirty.current.clear()
    const signal = unmounted.current.signal
    const requestedAt = performance.now()
    for (const id of ids) resultsRequestedAt.current.set(id, requestedAt)
    const fetched = await mapWithLimit(ids, MAX_PARALLEL_REQUESTS, async (id) => {
      try {
        return { id, results: await recentResults(id, signal) }
      } catch {
        return null // the next full load will try again
      }
    })
    if (signal.aborted) return
    const byId = new Map(fetched.filter((item) => item !== null).map((item) => [item.id, item.results]))
    setViews((previous) =>
      previous?.map((view) => {
        const results = byId.get(view.monitor.id)
        // a newer request for the same monitor may have answered first
        return results && resultsRequestedAt.current.get(view.monitor.id) === requestedAt
          ? { monitor: view.monitor, results }
          : view
      }) ?? null,
    )
  }

  useLiveMessages((message) => {
    switch (message.type) {
      case 'check.result':
        // a monitor that isn't listed yet comes with the full reload after monitor.changed
        if (!views?.some((view) => view.monitor.id === message.monitorId)) return
        dirty.current.add(message.monitorId)
        if (resultsTimer.current === undefined) {
          resultsTimer.current = setTimeout(() => void refreshResults(), MIN_RELOAD_GAP_MS)
        }
        return
      case 'ready':
      case 'monitor.changed':
      case 'incident.changed':
        reload()
    }
  })

  const uptimeById = new Map(uptime?.monitors.map((row) => [row.monitorId, row]) ?? [])

  function retry() {
    setError(null)
    setAttempt((n) => n + 1)
  }

  // The heading and layout stay mounted in every state; only the content below them changes.
  return (
    <div className="monitors-page">
      <div className="monitors-main">
        <h1>Monitors</h1>
        <p className="muted page-intro">The latest result, the last 30 checks and the uptime over 24 hours for each monitor.</p>

        {views === null && error && (
          <div className="load-error" role="alert">
            <p>Couldn't load monitors. {error}</p>
            <button type="button" className="button ghost" onClick={retry}>
              Try again
            </button>
          </div>
        )}
        {views === null && !error && <p className="muted">Loading monitors...</p>}

        {views !== null && error && (
          <p className="refresh-error" role="status">
            Couldn't refresh. Showing the last loaded data. {error}
          </p>
        )}

        {views === null ? null : views.length === 0 ? (
          <div className="empty-state">
            <h2>No monitors yet</h2>
            <p className="muted">
              {isAdmin ? 'Monitors you add will show up here.' : 'An admin can add monitors.'}
            </p>
          </div>
        ) : (
          <ul className="monitor-list">
            {views.map((view) => (
              <MonitorRow
                key={view.monitor.id}
                view={view}
                canEdit={isAdmin}
                uptime={uptime === null ? undefined : rowUptime(uptimeById.get(view.monitor.id))}
              />
            ))}
          </ul>
        )}
      </div>
      {views !== null && (
        <StatusSummary
          counts={countByStatus(views)}
          openIncidents={openIncidents}
          uptime={uptime === null ? undefined : overallUptime(uptime.monitors)}
        />
      )}
    </div>
  )
}
