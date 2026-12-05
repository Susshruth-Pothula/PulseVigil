import type { MonitorUptime, Slo } from '../api/uptime.ts'
import { formatTime } from '../incidents/format.ts'
import { budgetPercent, formatUptime } from './uptime.ts'

function uptimeText(uptime: number | null): string {
  return uptime === null ? 'No data' : formatUptime(uptime)
}

export function UptimePanel({ uptime }: { uptime: MonitorUptime }) {
  // Older data comes from hourly rollups, where maintenance is left out in whole hours. Only said for the
  // windows that actually reach that far back, with the time the backend says it's exact from.
  const roughWindows = uptime.windows.filter((window) => window.maintenanceExclusion === 'HOURLY_BEFORE_EXACT_FROM')

  return (
    <section className="uptime-panel" aria-labelledby="uptime-title">
      <h2 id="uptime-title">Uptime</h2>
      <dl className="stat-row uptime-row">
        {uptime.windows.map((window) => (
          <div key={window.window}>
            <dt>Uptime {window.window}</dt>
            <dd>{uptimeText(window.uptime)}</dd>
          </div>
        ))}
      </dl>
      {uptime.regions24h.length > 0 && (
        <p className="muted uptime-regions">
          Per region, 24h:{' '}
          {uptime.regions24h.map((region) => `${region.region} ${uptimeText(region.uptime)}`).join(' · ')}
        </p>
      )}
      {roughWindows.length > 0 && (
        <p className="muted uptime-note">
          {roughWindows.map((window) => window.window).join(' and ')}: before {formatTime(roughWindows[0].exactFrom)},
          maintenance is left out in whole hours, so a little time around each maintenance window isn't counted
          either.
        </p>
      )}
      <SloPanel slo={uptime.slo} />
    </section>
  )
}

function SloPanel({ slo }: { slo: Slo }) {
  return (
    <div className="slo-panel" role="group" aria-labelledby="slo-title">
      <div className="slo-head">
        <h3 id="slo-title">
          SLO: {formatUptime(slo.target)} over {slo.window}
        </h3>
        {/* null means no checks: neither met nor missed */}
        {slo.met !== null && (
          <span className={`slo-pill ${slo.met ? 'met' : 'missed'}`}>{slo.met ? 'Met' : 'Not met'}</span>
        )}
      </div>
      {slo.uptime === null || slo.errorBudgetRemaining === null ? (
        <p className="muted">No data yet</p>
      ) : (
        <SloBudget
          uptime={slo.uptime}
          remaining={slo.errorBudgetRemaining}
          used={slo.usedDowntimeMinutes}
          allowed={slo.allowedDowntimeMinutes}
          window={slo.window}
        />
      )}
    </div>
  )
}

type BudgetProps = { uptime: number; remaining: number; used: number | null; allowed: number; window: string }

function SloBudget({ uptime, remaining, used, allowed, window }: BudgetProps) {
  const percent = budgetPercent(remaining)
  const overspent = remaining < 0
  // the bar can't show less than nothing, the number next to it says how far below zero it is
  const width = Math.min(100, Math.max(0, percent))
  return (
    <>
      <p className="slo-uptime">
        Uptime {window}: <strong>{formatUptime(uptime)}</strong>
      </p>
      <div className="budget">
        <div className="budget-label">
          <span>Error budget left</span>
          <strong className={overspent ? 'overspent' : undefined}>
            {percent}%{overspent && ' (overspent)'}
          </strong>
        </div>
        <div className="budget-bar" aria-hidden="true">
          <div className={`budget-fill${overspent ? ' overspent' : ''}`} style={{ width: `${width}%` }} />
        </div>
      </div>
      {used !== null && (
        <p className="muted budget-minutes">
          About {used} of {allowed} min downtime budget used (an estimate: uptime counts checks, not minutes)
        </p>
      )}
    </>
  )
}
