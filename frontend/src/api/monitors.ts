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
