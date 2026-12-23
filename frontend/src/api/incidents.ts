import { apiFetch } from './client.ts'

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

export const INCIDENTS_PAGE_LIMIT = 100
export const MONITOR_INCIDENTS = 10

export function listIncidents(filter: IncidentFilter, limit: number, signal?: AbortSignal): Promise<Incident[]> {
  return apiFetch<Incident[]>(`/api/incidents?status=${filter}&limit=${limit}`, { signal })
}

export function monitorIncidents(monitorId: number, signal?: AbortSignal): Promise<Incident[]> {
  return apiFetch<Incident[]>(`/api/monitors/${monitorId}/incidents?limit=${MONITOR_INCIDENTS}`, { signal })
}

export type IncidentEvent = { id: number; kind: 'OPENED' | 'REOPENED' | 'RESOLVED' | 'ACKNOWLEDGED'; at: string }

export type IncidentDetail = {
  incident: Incident
  events: IncidentEvent[]
  eventsOmitted: number
  unrecordedReopens: number
}

export function getIncident(id: number, signal?: AbortSignal): Promise<IncidentDetail> {
  return apiFetch<IncidentDetail>(`/api/incidents/${id}`, { signal })
}

export function acknowledgeIncident(id: number): Promise<Incident> {
  return apiFetch<Incident>(`/api/incidents/${id}/acknowledge`, { method: 'POST' })
}
