export const LIVE_PATH = '/ws/updates'
export const UNAUTHORIZED_CLOSE = 4001
const FIRST_RETRY_MS = 1_000
const MAX_RETRY_MS = 30_000

export function reconnectDelay(attempt: number, random: () => number = Math.random): number {
  const base = Math.min(FIRST_RETRY_MS * 2 ** attempt, MAX_RETRY_MS)
  return Math.round(base * (0.8 + random() * 0.4))
}
