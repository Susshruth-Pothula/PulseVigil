import { ApiError, NetworkError } from './client.ts'

export type Overall = 'NONE' | 'MAJOR_OUTAGE' | 'PARTIAL_OUTAGE' | 'NO_DATA' | 'MAINTENANCE' | 'OPERATIONAL'
export type ServiceState = 'DOWN' | 'MAINTENANCE' | 'NO_DATA' | 'OPERATIONAL'

export type DayUptime = { date: string; uptime: number | null }

export type PublicService = {
  name: string
  status: ServiceState
  uptime90d: number | null
  days: DayUptime[]
}

export type PublicMaintenance = { title: string; startsAt: string; endsAt: string; monitors: string[] }

export type PublicIncident = { monitor: string; startedAt: string; resolvedAt: string | null }

export type PublicStatus = {
  title: string
  overall: Overall
  updatedAt: string
  monitors: PublicService[]
  maintenance: PublicMaintenance[]
  incidents: PublicIncident[]
}

export const STATUS_PATH = '/api/public/status'

export async function fetchPublicStatus(signal?: AbortSignal): Promise<PublicStatus> {
  let response: Response
  try {
    response = await fetch(STATUS_PATH, { signal, credentials: 'omit', headers: { Accept: 'application/json' } })
  } catch (error) {
    if (signal?.aborted) throw error
    throw new NetworkError()
  }
  if (!response.ok) {
    throw new ApiError(response.status, `Request failed (${response.status})`)
  }
  return (await response.json()) as PublicStatus
}
