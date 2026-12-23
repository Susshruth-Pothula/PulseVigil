export function formatDuration(ms: number): string {
  const minutes = Math.floor(Math.max(0, ms) / 60_000)
  if (minutes < 1) return 'under a minute'
  if (minutes < 60) return `${minutes} min`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return minutes % 60 === 0 ? `${hours} h` : `${hours} h ${minutes % 60} min`
  const days = Math.floor(hours / 24)
  return hours % 24 === 0 ? `${days} d` : `${days} d ${hours % 24} h`
}

export function formatTime(iso: string): string {
  return new Date(iso).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
}

export function incidentDuration(startedAt: string, resolvedAt: string | null, now = Date.now()): string {
  const end = resolvedAt === null ? now : Date.parse(resolvedAt)
  return formatDuration(end - Date.parse(startedAt))
}

export function regionsText(downRegions: number, requiredRegions: number): string {
  const regions = downRegions === 1 ? 'region' : 'regions'
  return `down in ${downRegions} ${regions}, ${requiredRegions} needed to confirm`
}

export function reopenText(reopenCount: number): string | null {
  if (reopenCount === 0) return null
  return reopenCount === 1 ? 'went down again once after recovering' : `went down again ${reopenCount} times after recovering`
}

export function formatClock(iso: string, now = Date.now()): string {
  const date = new Date(iso)
  const time: Intl.DateTimeFormatOptions = { hour: '2-digit', minute: '2-digit' }
  return date.toDateString() === new Date(now).toDateString()
    ? date.toLocaleTimeString(undefined, time)
    : date.toLocaleString(undefined, { day: 'numeric', month: 'short', ...time })
}

export function formatMoment(at: string | number, now = Date.now()): string {
  const date = new Date(at)
  return date.toDateString() === new Date(now).toDateString()
    ? date.toLocaleTimeString()
    : date.toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', second: '2-digit' })
}
