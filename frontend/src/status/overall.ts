import type { PublicStatus, ServiceState } from '../api/status.ts'

export const STATE_LABELS: Record<ServiceState, string> = {
  OPERATIONAL: 'Operational',
  DOWN: 'Down',
  MAINTENANCE: 'Maintenance',
  NO_DATA: 'No recent data',
}

export function overallText(status: PublicStatus): string {
  switch (status.overall) {
    case 'NONE':
      return 'No services are listed yet'
    case 'MAJOR_OUTAGE':
      return 'Major outage'
    case 'PARTIAL_OUTAGE':
      return 'Partial outage'
    case 'NO_DATA':
      return 'Some services have no recent data'
    case 'MAINTENANCE':
      return status.monitors.every((service) => service.status === 'MAINTENANCE')
        ? 'All services are under maintenance'
        : 'Maintenance on some services'
    case 'OPERATIONAL':
      return 'All systems operational'
  }
}

export type DayLevel = 'none' | 'full' | 'minor' | 'major'

export function dayLevel(uptime: number | null): DayLevel {
  if (uptime === null) return 'none'
  if (uptime >= 100) return 'full'
  if (uptime >= 99) return 'minor'
  return 'major'
}

export function daysSummary(days: { uptime: number | null }[]): string {
  const full = days.filter((day) => dayLevel(day.uptime) === 'full').length
  const none = days.filter((day) => dayLevel(day.uptime) === 'none').length
  const withDowntime = days.length - full - none
  const parts = [`${full} fully up`, `${withDowntime} with downtime`]
  if (none > 0) parts.push(`${none} without data`)
  return `Last ${days.length} days: ${parts.join(', ')}`
}

export function formatDay(date: string): string {
  return new Date(`${date}T00:00:00Z`).toLocaleDateString(undefined, {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    timeZone: 'UTC',
  })
}
