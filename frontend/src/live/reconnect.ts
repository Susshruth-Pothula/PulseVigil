export const LIVE_PATH = '/ws/updates'
export const UNAUTHORIZED_CLOSE = 4001
export const TOO_MANY_GUESTS_CLOSE = 4003
export const GUEST_TIME_LIMIT_CLOSE = 4004
const FIRST_RETRY_MS = 1_000
const MAX_RETRY_MS = 30_000
const BUSY_RETRY_MS = 60_000

export function reconnectDelay(attempt: number, random: () => number = Math.random): number {
  const base = Math.min(FIRST_RETRY_MS * 2 ** attempt, MAX_RETRY_MS)
  return Math.round(base * (0.8 + random() * 0.4))
}

export function busyRetryDelay(random: () => number = Math.random): number {
  return Math.round(BUSY_RETRY_MS * (0.8 + random() * 0.4))
}
