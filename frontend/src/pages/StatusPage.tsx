import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { isAbortError } from '../api/client.ts'
import { fetchPublicStatus, type PublicStatus } from '../api/status.ts'
import { formatTime, incidentDuration } from '../incidents/format.ts'
import { Logo } from '../layout/Logo.tsx'
import { formatUptime } from '../monitors/uptime.ts'
import { DayBars } from '../status/DayBars.tsx'
import { overallText, STATE_LABELS } from '../status/overall.ts'

export const STATUS_REFRESH_MS = 60_000

const STATE_CLASS = { OPERATIONAL: 'up', DOWN: 'down', MAINTENANCE: 'maintenance', NO_DATA: 'unknown' } as const

export function StatusPage() {
  const [status, setStatus] = useState<PublicStatus | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout> | undefined

    async function load() {
      try {
        const loaded = await fetchPublicStatus(controller.signal)
        if (controller.signal.aborted) return
        setStatus(loaded)
        setError(null)
      } catch (err) {
        if (controller.signal.aborted || isAbortError(err)) return
        setError(err instanceof Error ? err.message : 'Something went wrong.')
      }
      if (!controller.signal.aborted) {
        timer = setTimeout(load, STATUS_REFRESH_MS)
      }
    }

    load()
    return () => {
      controller.abort()
      clearTimeout(timer)
    }
  }, [])

  useEffect(() => {
    document.title = status ? status.title : 'Status'
  }, [status])

  return (
    <main className="status-page">
      <header className="status-header">
        <Logo />
        <h1>{status?.title ?? 'Status'}</h1>
      </header>

      {status === null && error && (
        <p className="load-error" role="alert">
          Couldn't load the status. {error}
        </p>
      )}
      {status === null && !error && <p className="muted">Loading status...</p>}
      {status !== null && error && (
        <p className="refresh-error" role="status">
          Couldn't refresh. Showing the status from {formatTime(status.updatedAt)}.
        </p>
      )}

      {status !== null && (
        <>
          <p className={`status-banner ${status.overall.toLowerCase()}`}>{overallText(status)}</p>

          {status.monitors.length > 0 && (
            <ul className="status-services" aria-label="Services">
              {status.monitors.map((service, index) => (
                <li key={`${index}-${service.name}`} className="status-service">
                  <div className="status-service-head">
                    <span className="status-service-name">{service.name}</span>
                    <span className="status-service-uptime">
                      {service.uptime90d === null ? 'No data' : `${formatUptime(service.uptime90d)} uptime`}
                    </span>
                    <span className={`status-pill ${STATE_CLASS[service.status]}`}>{STATE_LABELS[service.status]}</span>
                  </div>
                  <DayBars name={service.name} days={service.days} />
                </li>
              ))}
            </ul>
          )}

          {status.maintenance.length > 0 && (
            <section className="status-section" aria-labelledby="status-maintenance">
              <h2 id="status-maintenance">Maintenance</h2>
              <ul className="status-maintenance">
                {status.maintenance.map((window, index) => (
                  <li key={`${index}-${window.startsAt}`}>
                    <span className="status-item-title">{window.title}</span>
                    <span className="muted">
                      {formatTime(window.startsAt)} to {formatTime(window.endsAt)} · {window.monitors.join(', ')}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}

          <section className="status-section" aria-labelledby="status-incidents">
            <h2 id="status-incidents">Past incidents</h2>
            {status.incidents.length === 0 ? (
              <p className="muted">No incidents in the last 30 days.</p>
            ) : (
              <ul className="status-incidents">
                {status.incidents.map((incident, index) => (
                  <li key={`${index}-${incident.startedAt}`}>
                    <span className="status-item-title">{incident.monitor}</span>
                    <span className="muted">
                      {incident.resolvedAt === null
                        ? `Ongoing since ${formatTime(incident.startedAt)}`
                        : `${formatTime(incident.startedAt)}, down for ${incidentDuration(incident.startedAt, incident.resolvedAt)}`}
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </section>

          <p className="status-footer muted">
            Updated {formatTime(status.updatedAt)} · <Link to="/">Dashboard</Link>
          </p>
        </>
      )}
    </main>
  )
}
