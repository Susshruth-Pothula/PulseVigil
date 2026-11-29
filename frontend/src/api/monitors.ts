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

// how many past checks the list shows per monitor
export const RECENT_CHECKS = 30

export function listMonitors(signal?: AbortSignal): Promise<Monitor[]> {
  return apiFetch<Monitor[]>('/api/monitors', { signal })
}

// Newest first. The backend already sends them in that order, but sorting here means the page doesn't depend on it.
export async function recentResults(monitorId: number, signal?: AbortSignal): Promise<CheckResult[]> {
  const results = await apiFetch<CheckResult[]>(`/api/monitors/${monitorId}/results?limit=${RECENT_CHECKS}`, {
    signal,
  })
  return [...results].sort((a, b) => Date.parse(b.checkedAt) - Date.parse(a.checkedAt))
}
