import { useEffect, useState } from 'react'
import { isAbortError } from '../api/client.ts'
import { listIncidents, OPEN_COUNT_LIMIT } from '../api/incidents.ts'
import { useAuth } from '../auth/context.ts'
import { loadMonitorViews } from '../monitors/loadMonitors.ts'
import { MonitorRow } from '../monitors/MonitorRow.tsx'
import { countByStatus, type MonitorView } from '../monitors/status.ts'
import { StatusSummary } from '../monitors/StatusSummary.tsx'

// Until live updates arrive, the list reloads this long after the previous load finished.
export const REFRESH_MS = 30_000

export function MonitorsPage() {
  const { user } = useAuth()
  const isAdmin = user?.roles.includes('ADMIN') ?? false

  const [views, setViews] = useState<MonitorView[] | null>(null)
  const [openIncidents, setOpenIncidents] = useState<number | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout> | undefined

    async function load() {
      try {
        const [loaded, open] = await Promise.all([
          loadMonitorViews(controller.signal),
          // the count is extra: if it fails, the monitors still show
          listIncidents('open', OPEN_COUNT_LIMIT, controller.signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
        ])
        setViews(loaded)
        setOpenIncidents(open === null ? null : open.length)
        setError(null)
      } catch (err) {
        if (controller.signal.aborted || isAbortError(err)) return
        setError(err instanceof Error ? err.message : 'Something went wrong.')
      }
      // The next load is only planned once this one has finished, so loads never overlap.
      if (!controller.signal.aborted) {
        timer = setTimeout(load, REFRESH_MS)
      }
    }

    load()
    return () => {
      controller.abort()
      clearTimeout(timer)
    }
  }, [attempt])

  function retry() {
    setError(null)
    setAttempt((n) => n + 1)
  }

  // The heading and layout stay mounted in every state; only the content below them changes.
  return (
    <div className="monitors-page">
      <div className="monitors-main">
        <h1>Monitors</h1>
        <p className="muted page-intro">The latest result and the last 30 checks for each monitor.</p>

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
              <MonitorRow key={view.monitor.id} view={view} canEdit={isAdmin} />
            ))}
          </ul>
        )}
      </div>
      {views !== null && <StatusSummary counts={countByStatus(views)} openIncidents={openIncidents} />}
    </div>
  )
}
