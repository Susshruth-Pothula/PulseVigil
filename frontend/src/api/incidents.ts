import { apiFetch } from './client.ts'

// Shape matches IncidentResponse in the backend.
export type Incident = {
  id: number
  monitorId: number
  monitorName: string | null
  open: boolean
  startedAt: string
  resolvedAt: string | null
  downRegions: number
  requiredRegions: number
  cause: string | null
  reopenCount: number
  lastReopenedAt: string | null
  acknowledgedAt: string | null
  acknowledgedBy: string | null
}

export type IncidentFilter = 'open' | 'all'

// how many incidents the incidents page shows
export const INCIDENTS_PAGE_LIMIT = 100
// enough to count every open incident for the summary on the monitor list
export const OPEN_COUNT_LIMIT = 500
// how many past incidents the monitor detail page shows
export const MONITOR_INCIDENTS = 10

export function listIncidents(filter: IncidentFilter, limit: number, signal?: AbortSignal): Promise<Incident[]> {
  return apiFetch<Incident[]>(`/api/incidents?status=${filter}&limit=${limit}`, { signal })
}

export function monitorIncidents(monitorId: number, signal?: AbortSignal): Promise<Incident[]> {
  return apiFetch<Incident[]>(`/api/monitors/${monitorId}/incidents?limit=${MONITOR_INCIDENTS}`, { signal })
}

// Admin only. Acknowledging again keeps the first acknowledgement; a resolved incident gives 409.
export function acknowledgeIncident(id: number): Promise<Incident> {
  return apiFetch<Incident>(`/api/incidents/${id}/acknowledge`, { method: 'POST' })
}
