export const LIVE_PATH = '/ws/updates'
// the backend closes with this when the login is missing, wrong or expired
export const UNAUTHORIZED_CLOSE = 4001
const FIRST_RETRY_MS = 1_000
const MAX_RETRY_MS = 30_000

// 1 s, 2 s, 4 s ... up to 30 s, each up to 20% shorter or longer, so after a backend restart
// every open dashboard doesn't reconnect at the same moment
export function reconnectDelay(attempt: number, random: () => number = Math.random): number {
  const base = Math.min(FIRST_RETRY_MS * 2 ** attempt, MAX_RETRY_MS)
  return Math.round(base * (0.8 + random() * 0.4))
}
