// Messages from the backend's live connection (/ws/updates). They only say what changed:
// pages reload the details from the API instead of trusting the event's contents.

export type IncidentChange = 'OPENED' | 'REOPENED' | 'RESOLVED' | 'ACKNOWLEDGED'
export type MonitorChange = 'CREATED' | 'UPDATED' | 'DELETED'

export type LiveEvent =
  | { type: 'check.result'; monitorId: number }
  | { type: 'incident.changed'; incidentId: number; monitorId: number; change: IncidentChange }
  | { type: 'monitor.changed'; monitorId: number; change: MonitorChange }

// "ready" is the backend accepting the login: sent on every (re)connect, so pages catch up then
export type LiveMessage = LiveEvent | { type: 'ready' }

const INCIDENT_CHANGES: readonly string[] = ['OPENED', 'REOPENED', 'RESOLVED', 'ACKNOWLEDGED']
const MONITOR_CHANGES: readonly string[] = ['CREATED', 'UPDATED', 'DELETED']

function isId(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value > 0
}

// Anything that isn't one of the messages above (bad JSON, unknown type, missing ids) gives null.
export function parseLiveMessage(data: unknown): LiveMessage | null {
  if (typeof data !== 'string') return null
  let body: unknown
  try {
    body = JSON.parse(data)
  } catch {
    return null
  }
  if (typeof body !== 'object' || body === null) return null
  const message = body as Record<string, unknown>
  switch (message.type) {
    case 'ready':
      return { type: 'ready' }
    case 'check.result':
      return isId(message.monitorId) ? { type: 'check.result', monitorId: message.monitorId } : null
    case 'incident.changed':
      return isId(message.incidentId) &&
        isId(message.monitorId) &&
        typeof message.change === 'string' &&
        INCIDENT_CHANGES.includes(message.change)
        ? {
            type: 'incident.changed',
            incidentId: message.incidentId,
            monitorId: message.monitorId,
            change: message.change as IncidentChange,
          }
        : null
    case 'monitor.changed':
      return isId(message.monitorId) && typeof message.change === 'string' && MONITOR_CHANGES.includes(message.change)
        ? { type: 'monitor.changed', monitorId: message.monitorId, change: message.change as MonitorChange }
        : null
    default:
      return null
  }
}
