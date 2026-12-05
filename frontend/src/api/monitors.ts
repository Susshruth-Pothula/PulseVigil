import { apiFetch } from './client.ts'

// Shapes match MonitorResponse and CheckResultResponse in the backend.
export type MonitorType = 'HTTP' | 'TLS' | 'DNS' | 'TCP'

export type Monitor = {
  id: number
  name: string
  type: MonitorType
  target: string
  intervalSeconds: number
  timeoutMs: number
  expectedStatus: number | null
  enabled: boolean
  createdAt: string
  updatedAt: string
  // in an active maintenance window: checks run, but no incidents open
  inMaintenance: boolean
}

export type CheckResult = {
  checkedAt: string
  status: 'UP' | 'DOWN'
  responseTimeMs: number
  statusCode: number | null
  error: string | null
}

// What create and update send. expectedStatus is left out (not null, not 0) when there isn't one.
export type MonitorInput = {
  name: string
  type: MonitorType
  target: string
  intervalSeconds: number
  timeoutMs: number
  expectedStatus?: number
  enabled: boolean
}

export function getMonitor(id: number, signal?: AbortSignal): Promise<Monitor> {
  return apiFetch<Monitor>(`/api/monitors/${id}`, { signal })
}

export function createMonitor(input: MonitorInput): Promise<Monitor> {
  return apiFetch<Monitor>('/api/monitors', { method: 'POST', body: JSON.stringify(input) })
}

// PUT replaces the whole monitor, so input always carries every field
export function updateMonitor(id: number, input: MonitorInput): Promise<Monitor> {
  return apiFetch<Monitor>(`/api/monitors/${id}`, { method: 'PUT', body: JSON.stringify(input) })
}

// Deletes the monitor; the database deletes its check results with it.
export function deleteMonitor(id: number): Promise<void> {
  return apiFetch<void>(`/api/monitors/${id}`, { method: 'DELETE' })
}

// Every field of a saved monitor, unchanged, as an update payload, with `changes` on top.
// Unlike the form, this keeps expectedStatus whatever the type, so nothing is lost by accident.
export function inputFrom(monitor: Monitor, changes: Partial<MonitorInput> = {}): MonitorInput {
  const input: MonitorInput = {
    name: monitor.name,
    type: monitor.type,
    target: monitor.target,
    intervalSeconds: monitor.intervalSeconds,
    timeoutMs: monitor.timeoutMs,
    enabled: monitor.enabled,
  }
  if (monitor.expectedStatus !== null) {
    input.expectedStatus = monitor.expectedStatus
  }
  return { ...input, ...changes }
}

// Pause or resume. Reads the monitor fresh first, so a change someone made after this page
// loaded isn't overwritten with older values.
export async function setMonitorEnabled(id: number, enabled: boolean): Promise<Monitor> {
  const fresh = await getMonitor(id)
  return updateMonitor(id, inputFrom(fresh, { enabled }))
}

// how many past checks the list shows per monitor
export const RECENT_CHECKS = 30
// how many past checks the detail page charts
export const CHART_CHECKS = 200

export function listMonitors(signal?: AbortSignal): Promise<Monitor[]> {
  return apiFetch<Monitor[]>('/api/monitors', { signal })
}

// Newest first. The backend already sends them in that order, but sorting here means the page doesn't depend on it.
export async function recentResults(
  monitorId: number,
  signal?: AbortSignal,
  limit: number = RECENT_CHECKS,
): Promise<CheckResult[]> {
  const results = await apiFetch<CheckResult[]>(`/api/monitors/${monitorId}/results?limit=${limit}`, { signal })
  return [...results].sort((a, b) => Date.parse(b.checkedAt) - Date.parse(a.checkedAt))
}
