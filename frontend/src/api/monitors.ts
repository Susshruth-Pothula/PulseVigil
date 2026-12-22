import { apiFetch } from './client.ts'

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
  onStatusPage: boolean
  createdAt: string
  updatedAt: string
  inMaintenance: boolean
}

export type CheckResult = {
  checkedAt: string
  status: 'UP' | 'DOWN'
  responseTimeMs: number
  statusCode: number | null
  error: string | null
}

export type RegionCheckResult = CheckResult & { region: string }

export type MonitorInput = {
  name: string
  type: MonitorType
  target: string
  intervalSeconds: number
  timeoutMs: number
  expectedStatus?: number
  enabled: boolean
  onStatusPage: boolean
}

export function getMonitor(id: number, signal?: AbortSignal): Promise<Monitor> {
  return apiFetch<Monitor>(`/api/monitors/${id}`, { signal })
}

export function createMonitor(input: MonitorInput): Promise<Monitor> {
  return apiFetch<Monitor>('/api/monitors', { method: 'POST', body: JSON.stringify(input) })
}

export function updateMonitor(id: number, input: MonitorInput): Promise<Monitor> {
  return apiFetch<Monitor>(`/api/monitors/${id}`, { method: 'PUT', body: JSON.stringify(input) })
}

export function deleteMonitor(id: number): Promise<void> {
  return apiFetch<void>(`/api/monitors/${id}`, { method: 'DELETE' })
}

export function inputFrom(monitor: Monitor, changes: Partial<MonitorInput> = {}): MonitorInput {
  const input: MonitorInput = {
    name: monitor.name,
    type: monitor.type,
    target: monitor.target,
    intervalSeconds: monitor.intervalSeconds,
    timeoutMs: monitor.timeoutMs,
    enabled: monitor.enabled,
    onStatusPage: monitor.onStatusPage,
  }
  if (monitor.expectedStatus !== null) {
    input.expectedStatus = monitor.expectedStatus
  }
  return { ...input, ...changes }
}

export async function setMonitorEnabled(id: number, enabled: boolean): Promise<Monitor> {
  const fresh = await getMonitor(id)
  return updateMonitor(id, inputFrom(fresh, { enabled }))
}

export const RECENT_CHECKS = 30
export const CHART_CHECKS = 200

export function listMonitors(signal?: AbortSignal): Promise<Monitor[]> {
  return apiFetch<Monitor[]>('/api/monitors', { signal })
}

export async function regionResults(
  monitorId: number,
  limit: number,
  signal?: AbortSignal,
): Promise<RegionCheckResult[]> {
  const results = await apiFetch<RegionCheckResult[]>(`/api/monitors/${monitorId}/results?limit=${limit}`, { signal })
  return [...results].sort((a, b) => Date.parse(b.checkedAt) - Date.parse(a.checkedAt))
}

export async function recentResults(
  monitorId: number,
  signal?: AbortSignal,
  limit: number = RECENT_CHECKS,
): Promise<CheckResult[]> {
  const results = await apiFetch<CheckResult[]>(`/api/monitors/${monitorId}/results?limit=${limit}`, { signal })
  return [...results].sort((a, b) => Date.parse(b.checkedAt) - Date.parse(a.checkedAt))
}
