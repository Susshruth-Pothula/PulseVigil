import { apiFetch } from './client.ts'

// Shapes match UptimeResponses in the backend. Uptime is a percentage the backend already rounded down to
// 3 decimals, or null when there were no checks to count.

export type MaintenanceExclusion = 'EXACT' | 'HOURLY_BEFORE_EXACT_FROM'

export type WindowUptime = {
  window: string
  from: string
  to: string
  uptime: number | null
  checks: number
  upChecks: number
  maintenanceExclusion: MaintenanceExclusion
  exactFrom: string
}

export type RegionUptime = {
  region: string
  uptime: number | null
  checks: number
  upChecks: number
}

// met, errorBudgetRemaining and usedDowntimeMinutes are null when there were no checks
export type Slo = {
  target: number
  window: string
  uptime: number | null
  met: boolean | null
  errorBudgetRemaining: number | null
  allowedDowntimeMinutes: number
  usedDowntimeMinutes: number | null
}

export type MonitorUptime = {
  monitorId: number
  windows: WindowUptime[]
  regions24h: RegionUptime[]
  slo: Slo
}

export type UptimeRow = {
  monitorId: number
  name: string
  uptime: number | null
  checks: number
  upChecks: number
}

export type AllUptime = {
  window: string
  from: string
  to: string
  maintenanceExclusion: MaintenanceExclusion
  exactFrom: string
  monitors: UptimeRow[]
}

// what the monitor list shows
export const LIST_WINDOW = '24h'

export function listUptime(signal?: AbortSignal): Promise<AllUptime> {
  return apiFetch<AllUptime>(`/api/uptime?window=${LIST_WINDOW}`, { signal })
}

export function monitorUptime(monitorId: number, signal?: AbortSignal): Promise<MonitorUptime> {
  return apiFetch<MonitorUptime>(`/api/monitors/${monitorId}/uptime`, { signal })
}
