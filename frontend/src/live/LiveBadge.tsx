import { useLive, type LiveStatus } from './context.ts'

const LABELS: Record<LiveStatus, string> = {
  connecting: 'Connecting...',
  live: 'Live',
  reconnecting: 'Reconnecting...',
  off: 'Offline, refreshing every 30 s',
}

// Shows whether the dashboard is getting live updates or falling back to refreshing on a timer.
export function LiveBadge() {
  const { status } = useLive()
  return (
    <p className={`live-badge live-${status}`} role="status">
      <span className="live-dot" aria-hidden="true" />
      {LABELS[status]}
    </p>
  )
}
