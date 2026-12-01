import { useEffect, useState } from 'react'
import { isAbortError } from '../api/client.ts'
import { INCIDENTS_PAGE_LIMIT, listIncidents, type Incident, type IncidentFilter } from '../api/incidents.ts'
import { useAuth } from '../auth/context.ts'
import { IncidentList } from '../incidents/IncidentList.tsx'
import { REFRESH_MS } from './MonitorsPage.tsx'

const FILTERS: { value: IncidentFilter; label: string }[] = [
  { value: 'open', label: 'Ongoing' },
  { value: 'all', label: 'All' },
]

export function IncidentsPage() {
  const { user } = useAuth()
  const isAdmin = user?.roles.includes('ADMIN') ?? false

  const [filter, setFilter] = useState<IncidentFilter>('open')
  const [incidents, setIncidents] = useState<Incident[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  // Same refresh loop as the monitor list. Changing the filter or bumping `attempt` restarts it.
  useEffect(() => {
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout> | undefined

    async function load() {
      try {
        setIncidents(await listIncidents(filter, INCIDENTS_PAGE_LIMIT, controller.signal))
        setError(null)
      } catch (err) {
        if (controller.signal.aborted || isAbortError(err)) return
        setError(err instanceof Error ? err.message : 'Something went wrong.')
      }
      if (!controller.signal.aborted) {
        timer = setTimeout(load, REFRESH_MS)
      }
    }

    load()
    return () => {
      controller.abort()
      clearTimeout(timer)
    }
  }, [filter, attempt])

  function choose(next: IncidentFilter) {
    if (next === filter) return
    // don't show the other filter's list under the new heading while it loads
    setIncidents(null)
    setError(null)
    setFilter(next)
  }

  function reload() {
    setAttempt((n) => n + 1)
  }

  return (
    <div className="incidents-page">
      <h1>Incidents</h1>
      <p className="muted page-intro">
        An incident opens when most regions see a monitor down, and closes when most see it up again.
      </p>

      <div className="filter-tabs" role="group" aria-label="Show">
        {FILTERS.map(({ value, label }) => (
          <button
            key={value}
            type="button"
            className={`filter-tab${filter === value ? ' active' : ''}`}
            aria-pressed={filter === value}
            onClick={() => choose(value)}
          >
            {label}
          </button>
        ))}
      </div>

      {incidents === null && error && (
        <div className="load-error" role="alert">
          <p>Couldn't load incidents. {error}</p>
          <button type="button" className="button ghost" onClick={reload}>
            Try again
          </button>
        </div>
      )}
      {incidents === null && !error && <p className="muted">Loading incidents...</p>}
      {incidents !== null && error && (
        <p className="refresh-error" role="status">
          Couldn't refresh. Showing the last loaded data. {error}
        </p>
      )}

      {incidents !== null && (
        <IncidentList
          incidents={incidents}
          canAcknowledge={isAdmin}
          showMonitor
          onChanged={reload}
          empty={
            <div className="empty-state">
              <h2>{filter === 'open' ? 'No ongoing incidents' : 'No incidents yet'}</h2>
              <p className="muted">
                {filter === 'open'
                  ? 'Every monitor is up, or not enough regions agree that one is down.'
                  : 'Nothing has gone down so far.'}
              </p>
            </div>
          }
        />
      )}
    </div>
  )
}
