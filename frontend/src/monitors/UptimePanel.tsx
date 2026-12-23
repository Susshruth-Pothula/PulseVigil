import type { MonitorUptime, Slo } from '../api/uptime.ts'
import { formatTime } from '../incidents/format.ts'
import { budgetPercent, formatUptime } from './uptime.ts'

function uptimeText(uptime: number | null): string {
  return uptime === null ? 'No data' : formatUptime(uptime)
}

export function UptimePanel({ uptime, average }: { uptime: MonitorUptime | null; average: number | null }) {
  const roughWindows =
    uptime?.windows.filter((window) => window.maintenanceExclusion === 'HOURLY_BEFORE_EXACT_FROM') ?? []

  return (
    <section className="figures-section" aria-label="Uptime, response and SLO">
      <div className="figures">
        <dl>
          {uptime?.windows.map((window) => (
            <div key={window.window}>
              <dt>Uptime {window.window}</dt>
              <dd className="num">{uptimeText(window.uptime)}</dd>
            </div>
          ))}
          <div>
            <dt>Average response</dt>
            <dd className="num">{average === null ? '–' : `${average} ms`}</dd>
          </div>
        </dl>
        {uptime && <SloFigure slo={uptime.slo} />}
      </div>
      {uptime === null && <p className="muted uptime-note">Couldn't load uptime.</p>}
      {roughWindows.length > 0 && (
        <p className="muted uptime-note">
          {roughWindows.map((window) => window.window).join(' and ')}: before {formatTime(roughWindows[0].exactFrom)},
          maintenance is left out in whole hours, so a little time around each maintenance window isn't counted
          either.
        </p>
      )}
    </section>
  )
}

function SloFigure({ slo }: { slo: Slo }) {
  const remaining = slo.uptime === null ? null : slo.errorBudgetRemaining
  const overspent = remaining !== null && remaining < 0
  const percent = remaining === null ? null : budgetPercent(remaining)

  return (
    <div className="slo-figure" role="group" aria-labelledby="slo-title">
      <h3 id="slo-title">
        SLO: {formatUptime(slo.target)} over {slo.window}
        {slo.met !== null && (
          <span className={`slo-pill ${slo.met ? 'met' : 'missed'}`}>{slo.met ? 'Met' : 'Not met'}</span>
        )}
      </h3>
      {percent === null ? (
        <p className="muted">No data yet</p>
      ) : (
        <>
          <p className="budget-label">
            Error budget left{' '}
            <strong className={`num${overspent ? ' overspent' : ''}`}>
              {percent}%{overspent && ' (overspent)'}
            </strong>
          </p>
          <div className="budget-bar" aria-hidden="true">
            <div
              className={`budget-fill${overspent ? ' overspent' : ''}`}
              style={{ width: `${Math.min(100, Math.max(0, percent))}%` }}
            />
          </div>
          {slo.usedDowntimeMinutes !== null && (
            <p className="muted budget-minutes">
              About {slo.usedDowntimeMinutes} of {slo.allowedDowntimeMinutes} min downtime budget used (an estimate:
              uptime counts checks, not minutes)
            </p>
          )}
        </>
      )}
    </div>
  )
}
