import { useLive, type LiveStatus } from './context.ts'

const LABELS: Record<LiveStatus, string> = {
  connecting: 'Connecting...',
  live: 'Live',
  reconnecting: 'Reconnecting...',
  busy: 'Live updates busy, refreshing every 30 s',
  off: 'Offline, refreshing every 30 s',
}

export function LiveBadge() {
  const { status } = useLive()
  return (
    <p className={`live-badge live-${status}`} role="status">
      <span className="live-dot" aria-hidden="true" />
      {LABELS[status]}
    </p>
  )
}
