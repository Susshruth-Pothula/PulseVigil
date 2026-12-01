import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../api/client.ts'
import { acknowledgeIncident, type Incident } from '../api/incidents.ts'
import { formatTime, incidentDuration, regionsText, reopenText } from './format.ts'

type Props = {
  incidents: Incident[]
  canAcknowledge: boolean
  // the incidents page names the monitor; the monitor's own page doesn't need to
  showMonitor: boolean
  // reload the list after an acknowledgement, or after one failed because the incident changed
  onChanged: () => void
  // shown instead of the list when there are no incidents. It's rendered here, not by the page,
  // so a message about a failed acknowledgement stays visible when the reload empties the list.
  empty: ReactNode
}

function acknowledgeMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // Neutral on purpose: the reload after it may fail, so this can't promise the list is up to date.
    if (error.status === 409 || error.status === 404) {
      return "This incident could not be acknowledged because its state changed or it no longer exists."
    }
    if (error.status === 403) return "You don't have permission to acknowledge incidents."
  }
  return error instanceof Error ? error.message : 'Something went wrong. Try again.'
}

export function IncidentList({ incidents, canAcknowledge, showMonitor, onChanged, empty }: Props) {
  const [busyId, setBusyId] = useState<number | null>(null)
  const [message, setMessage] = useState<string | null>(null)

  async function acknowledge(id: number) {
    setBusyId(id)
    setMessage(null)
    try {
      await acknowledgeIncident(id)
      onChanged()
    } catch (error) {
      setMessage(acknowledgeMessage(error))
      // 409 and 404 mean the incident changed under us, so show what it looks like now
      if (error instanceof ApiError && (error.status === 409 || error.status === 404)) onChanged()
    } finally {
      setBusyId(null)
    }
  }

  return (
    <>
      {message && (
        <p className="form-error" role="alert">
          {message}
        </p>
      )}
      {incidents.length === 0 ? (
        empty
      ) : (
        <ul className="incident-list">
          {incidents.map((incident) => {
            const reopened = reopenText(incident.reopenCount)
            return (
              <li key={incident.id} className={`incident-row ${incident.open ? 'open' : 'resolved'}`}>
                <span className={`status-pill ${incident.open ? 'down' : 'up'}`}>
                  {incident.open ? 'Ongoing' : 'Resolved'}
                </span>
                <div className="incident-main">
                  {showMonitor && (
                    <Link to={`/monitors/${incident.monitorId}`} className="incident-monitor">
                      {incident.monitorName ?? `Monitor ${incident.monitorId}`}
                    </Link>
                  )}
                  <p className="incident-cause">{incident.cause ?? 'No error message'}</p>
                  <p className="muted incident-meta">
                    Started {formatTime(incident.startedAt)} · {incident.open ? 'down for ' : 'lasted '}
                    {incidentDuration(incident.startedAt, incident.resolvedAt)} ·{' '}
                    {regionsText(incident.downRegions, incident.requiredRegions)}
                    {reopened && ` · ${reopened}`}
                  </p>
                  {incident.acknowledgedBy && incident.acknowledgedAt && (
                    <p className="incident-ack">
                      Acknowledged by {incident.acknowledgedBy} at {formatTime(incident.acknowledgedAt)}
                    </p>
                  )}
                </div>
                {canAcknowledge && incident.open && !incident.acknowledgedAt && (
                  <button
                    type="button"
                    className="button ghost"
                    onClick={() => acknowledge(incident.id)}
                    disabled={busyId !== null}
                  >
                    {busyId === incident.id ? 'Acknowledging...' : 'Acknowledge'}
                  </button>
                )}
              </li>
            )
          })}
        </ul>
      )}
    </>
  )
}
