import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError, isAbortError } from '../api/client.ts'
import {
  CHART_CHECKS,
  deleteMonitor,
  getMonitor,
  regionResults,
  setMonitorEnabled,
  type Monitor,
  type RegionCheckResult,
} from '../api/monitors.ts'
import { monitorIncidents, type Incident } from '../api/incidents.ts'
import { monitorUptime, type MonitorUptime } from '../api/uptime.ts'
import { useAuth } from '../auth/context.ts'
import { useLiveMessages } from '../live/context.ts'
import { useRefreshLoop } from '../live/useRefreshLoop.ts'
import { IncidentList } from '../incidents/IncidentList.tsx'
import { regionOrder, summarize } from '../monitors/chartGeometry.ts'
import type { Histories } from '../monitors/incidentMarkers.ts'
import { loadHistories, type KnownHistories } from '../monitors/loadHistories.ts'
import { QuorumPanel } from '../monitors/QuorumPanel.tsx'
import { DETAIL_COLUMNS, resultsLimit } from '../monitors/regionLanes.ts'
import { ResponseTimeChart } from '../monitors/ResponseTimeChart.tsx'
import { formatInterval } from '../monitors/status.ts'
import { UptimePanel } from '../monitors/UptimePanel.tsx'
import { useQuorum } from '../quorum/context.ts'

type Loaded = {
  monitor: Monitor
  results: RegionCheckResult[]
  incidents: Incident[] | null
  histories: Histories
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

  const { snapshot, error: quorumError, settled, reload: reloadQuorum } = useQuorum()
  const quorum = snapshot?.monitors.get(id) ?? null
  const configured = snapshot?.regions
  const limit = Math.max(CHART_CHECKS, resultsLimit(configured?.length ?? 1, DETAIL_COLUMNS))
  const knownHistories = useRef<KnownHistories>(new Map())

  const reload = useRefreshLoop(
    async (signal) => {
      try {
        const [monitor, results, incidents, uptime] = await Promise.all([
          getMonitor(id, signal),
          regionResults(id, limit, signal),
          monitorIncidents(id, signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
          monitorUptime(id, signal).catch((err: unknown) => {
            if (isAbortError(err)) throw err
            return null
          }),
        ])
        const histories = await loadHistories(incidents ?? [], monitor, results, knownHistories.current, signal)
        if (signal.aborted) return
        setData((previous) => ({
          monitor,
          results,
          incidents: incidents ?? previous?.incidents ?? null,
          histories: incidents === null ? (previous?.histories ?? histories) : histories,
          incidentsStale: incidents === null && (previous?.incidents ?? null) !== null,
          uptime: uptime ?? previous?.uptime ?? null,
          uptimeStale: uptime === null && (previous?.uptime ?? null) !== null,
        }))
        setError(null)
      } catch (err) {
        if (signal.aborted || isAbortError(err)) return
        if (err instanceof ApiError && err.status === 404) {
          setNotFound(true)
          return
        }
        setError(err instanceof Error ? err.message : 'Something went wrong.')
      }
    },
    [id, attempt, limit],
    validId && !notFound,
  )

  useLiveMessages((message) => {
    if (message.type === 'ready') {
      reload()
    } else if (message.monitorId === id) {
      if (message.type === 'monitor.changed' && message.change === 'DELETED') {
        setNotFound(true)
      } else {
        reload()
        if (message.type === 'check.result') reloadQuorum()
      }
    }
  })

  useEffect(() => {
    if (confirmingDelete) cancelDeleteRef.current?.focus()
  }, [confirmingDelete])

  function isGone(err: unknown): boolean {
    return err instanceof ApiError && err.status === 404
  }

  async function togglePaused() {
    if (!data) return
    setBusy(true)
    setActionError(null)
    try {
      await setMonitorEnabled(id, !data.monitor.enabled)
      setAttempt((n) => n + 1)
      reloadQuorum()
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

  const results = data?.results
  const regions = useMemo(() => regionOrder(configured ?? [], results ?? []), [configured, results])
  const chartResults = useMemo(() => results?.slice(0, CHART_CHECKS) ?? [], [results])
  const average = useMemo(() => summarize(chartResults).average, [chartResults])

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

  return (
    <div className="detail-page">
      <p className="breadcrumb">
        <Link to="/">Monitors</Link>
      </p>
      <div className="detail-header">
        <div className="detail-title">
          <h1>
            {monitor?.name ?? 'Monitor'}
            {monitor?.inMaintenance && <span className="tag">Maintenance</span>}
          </h1>
          {monitor && (
            <p className="muted detail-meta">
              {monitor.type} check
              {monitor.target && (
                <>
                  {' '}
                  of <code>{monitor.target}</code>
                </>
              )}{' '}
              every {formatInterval(monitor.intervalSeconds)}
              {monitor.expectedStatus !== null && `, expects HTTP ${monitor.expectedStatus}`}, times out after{' '}
              {monitor.timeoutMs} ms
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

      {data && (
        <>
          <QuorumPanel
            monitor={data.monitor}
            quorum={quorum}
            feedError={quorumError}
            loading={!settled}
            regions={regions}
            results={data.results}
            limit={limit}
            incidents={data.incidents}
            histories={data.histories}
            uptime={data.uptime?.regions24h ?? null}
          />

          {data.uptimeStale && (
            <p className="refresh-error" role="status">
              Couldn't refresh uptime. Showing the last loaded numbers.
            </p>
          )}
          <UptimePanel uptime={data.uptime} average={average} />

          <ResponseTimeChart results={chartResults} regions={regions} intervalSeconds={data.monitor.intervalSeconds} />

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
