import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError, isAbortError } from '../api/client.ts'
import {
  CHART_CHECKS,
  deleteMonitor,
  getMonitor,
  recentResults,
  setMonitorEnabled,
  type CheckResult,
  type Monitor,
} from '../api/monitors.ts'
import { monitorIncidents, type Incident } from '../api/incidents.ts'
import { monitorUptime, type MonitorUptime } from '../api/uptime.ts'
import { useAuth } from '../auth/context.ts'
import { useLiveMessages } from '../live/context.ts'
import { useRefreshLoop } from '../live/useRefreshLoop.ts'
import { IncidentList } from '../incidents/IncidentList.tsx'
import { summarize } from '../monitors/chartGeometry.ts'
import { HeartbeatBars } from '../monitors/HeartbeatBars.tsx'
import { ResponseTimeChart } from '../monitors/ResponseTimeChart.tsx'
import { formatInterval, STATUS_LABELS, statusOf } from '../monitors/status.ts'
import { UptimePanel } from '../monitors/UptimePanel.tsx'

// incidents and uptime are null when they couldn't be loaded yet; the rest of the page still shows.
// The *Stale flags mean the last refresh of them failed and what's shown is from before.
type Loaded = {
  monitor: Monitor
  results: CheckResult[]
  incidents: Incident[] | null
  incidentsStale: boolean
  uptime: MonitorUptime | null
  uptimeStale: boolean
}

function actionMessage(error: unknown): string {
  if (error instanceof ApiError && error.status === 403) return "You don't have permission to change monitors."
  return error instanceof Error ? error.message : 'Something went wrong. Try again.'
}

export function MonitorDetailPage() {
  const { user } = useAuth()
  const isAdmin = user?.roles.includes('ADMIN') ?? false
  const navigate = useNavigate()
  const params = useParams()
  const id = Number(params.id)
  const validId = Number.isInteger(id) && id > 0

  const [data, setData] = useState<Loaded | null>(null)
  const [notFound, setNotFound] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState<string | null>(null)
  const [confirmingDelete, setConfirmingDelete] = useState(false)
  const cancelDeleteRef = useRef<HTMLButtonElement>(null)

  // Same loop as the list: loads never overlap, and bumping `attempt` restarts it and cancels a
  // load in flight. Once the monitor is known to be gone there's nothing left to refresh, so the
  // loop stops (that also cancels a load in flight and its timer).
  const reload = useRefreshLoop(
    async (signal) => {
      try {
        const [monitor, results, incidents, uptime] = await Promise.all([
          getMonitor(id, signal),
          recentResults(id, signal, CHART_CHECKS),
          monitorIncidents(id, signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
          monitorUptime(id, signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
        ])
        if (signal.aborted) return
        // If only the incidents failed, keep showing the ones already on screen instead of
        // replacing the list, so a message under them (e.g. a failed acknowledge) stays too.
        setData((previous) => ({
          monitor,
          results,
          incidents: incidents ?? previous?.incidents ?? null,
          incidentsStale: incidents === null && (previous?.incidents ?? null) !== null,
          uptime: uptime ?? previous?.uptime ?? null,
          uptimeStale: uptime === null && (previous?.uptime ?? null) !== null,
        }))
        setError(null)
      } catch (err) {
        if (signal.aborted || isAbortError(err)) return
        if (err instanceof ApiError && err.status === 404) {
          setNotFound(true) // stops the loop
          return
        }
        setError(err instanceof Error ? err.message : 'Something went wrong.')
      }
    },
    [id, attempt],
    validId && !notFound,
  )

  // only this monitor's events matter here; anything about it reloads the whole page
  useLiveMessages((message) => {
    if (message.type === 'ready') {
      reload()
    } else if (message.monitorId === id) {
      if (message.type === 'monitor.changed' && message.change === 'DELETED') {
        setNotFound(true)
      } else {
        reload()
      }
    }
  })

  // When the delete confirmation opens, start on Cancel, the safe choice.
  useEffect(() => {
    if (confirmingDelete) cancelDeleteRef.current?.focus()
  }, [confirmingDelete])

  // A 404 from an action means someone else deleted the monitor while this page was open.
  function isGone(err: unknown): boolean {
    return err instanceof ApiError && err.status === 404
  }

  async function togglePaused() {
    if (!data) return
    setBusy(true)
    setActionError(null)
    try {
      await setMonitorEnabled(id, !data.monitor.enabled)
      setAttempt((n) => n + 1) // reload straight away to show the saved state
    } catch (err) {
      if (isGone(err)) setNotFound(true)
      else setActionError(actionMessage(err))
    } finally {
      setBusy(false)
    }
  }

  async function confirmDelete() {
    setBusy(true)
    setActionError(null)
    try {
      await deleteMonitor(id)
      navigate('/', { replace: true })
    } catch (err) {
      if (isGone(err)) setNotFound(true)
      else setActionError(actionMessage(err))
      setBusy(false)
    }
  }

  if (!validId || notFound) {
    return (
      <>
        <h1>Monitor not found</h1>
        <p className="muted">
          It may have been deleted. <Link to="/">Back to monitors</Link>
        </p>
      </>
    )
  }

  const monitor = data?.monitor
  const results = data?.results ?? null
  const status = data ? statusOf({ monitor: data.monitor, results: data.results }) : null
  const latest = results?.[0]
  const summary = results ? summarize(results) : null

  // One heading and layout in every state; only the content below changes.
  return (
    <div className="detail-page">
      <p className="breadcrumb">
        <Link to="/">Monitors</Link>
      </p>
      <div className="detail-header">
        <div className="detail-title">
          <h1>{monitor?.name ?? 'Monitor'}</h1>
          {monitor && (
            <p className="muted detail-meta">
              {monitor.type} · every {formatInterval(monitor.intervalSeconds)} · <span className="target">{monitor.target}</span>
            </p>
          )}
        </div>
        {isAdmin && monitor && (
          <div className="detail-actions">
            <Link to={`/monitors/${monitor.id}/edit`} className="button ghost">
              Edit
            </Link>
            <button type="button" className="button ghost" onClick={togglePaused} disabled={busy}>
              {monitor.enabled ? 'Pause' : 'Resume'}
            </button>
            <button type="button" className="button danger" onClick={() => setConfirmingDelete(true)} disabled={busy}>
              Delete
            </button>
          </div>
        )}
      </div>

      {confirmingDelete && monitor && (
        <div className="confirm-panel" role="group" aria-labelledby="delete-question">
          <p id="delete-question">
            Delete “{monitor.name}”? This also deletes all of its check results. This can't be undone.
          </p>
          <div className="form-actions">
            <button type="button" className="button danger" onClick={confirmDelete} disabled={busy}>
              {busy ? 'Deleting...' : 'Delete monitor'}
            </button>
            <button
              ref={cancelDeleteRef}
              type="button"
              className="button ghost"
              onClick={() => setConfirmingDelete(false)}
              disabled={busy}
            >
              Cancel
            </button>
          </div>
        </div>
      )}

      {actionError && (
        <p className="form-error" role="alert">
          {actionError}
        </p>
      )}

      {!data && error && (
        <div className="load-error" role="alert">
          <p>Couldn't load this monitor. {error}</p>
          <button type="button" className="button ghost" onClick={() => setAttempt((n) => n + 1)}>
            Try again
          </button>
        </div>
      )}
      {!data && !error && <p className="muted">Loading...</p>}
      {data && error && (
        <p className="refresh-error" role="status">
          Couldn't refresh. Showing the last loaded data. {error}
        </p>
      )}

      {data && status && (
        <>
          <div className="status-strip">
            <HeartbeatBars results={data.results} />
            <span className="status-tags">
              {data.monitor.inMaintenance && <span className="maintenance-badge">Maintenance</span>}
              <span className={`status-pill ${status}`}>{STATUS_LABELS[status]}</span>
            </span>
          </div>
          {latest?.status === 'DOWN' && latest.error && monitor?.enabled && (
            <p className="latest-error">Last check failed: {latest.error}</p>
          )}

          <dl className="stat-row">
            <div>
              <dt>Latest response</dt>
              <dd>{latest ? `${latest.responseTimeMs} ms` : '–'}</dd>
            </div>
            <div>
              <dt>Average response</dt>
              <dd>{summary?.average === null || !summary ? '–' : `${summary.average} ms`}</dd>
            </div>
          </dl>

          {data.uptimeStale && (
            <p className="refresh-error" role="status">
              Couldn't refresh uptime. Showing the last loaded numbers.
            </p>
          )}
          {data.uptime === null ? (
            <p className="muted">Couldn't load uptime.</p>
          ) : (
            <UptimePanel uptime={data.uptime} />
          )}

          <ResponseTimeChart results={data.results} intervalSeconds={data.monitor.intervalSeconds} />

          <section className="incidents-panel" aria-labelledby="incidents-title">
            <h2 id="incidents-title">Incidents</h2>
            {data.incidentsStale && (
              <p className="refresh-error" role="status">
                Couldn't refresh incidents. Showing the last loaded ones.
              </p>
            )}
            {data.incidents === null ? (
              <p className="muted">Couldn't load incidents.</p>
            ) : (
              <IncidentList
                incidents={data.incidents}
                canAcknowledge={isAdmin}
                showMonitor={false}
                onChanged={() => setAttempt((n) => n + 1)}
                empty={<p className="muted">No incidents for this monitor yet.</p>}
              />
            )}
          </section>
        </>
      )}
    </div>
  )
}
