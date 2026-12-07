import { useState, type KeyboardEvent } from 'react'
import type { DayUptime } from '../api/status.ts'
import { formatUptime } from '../monitors/uptime.ts'
import { dayLevel, daysSummary, formatDay } from './overall.ts'

function dayText(day: DayUptime): string {
  return `${formatDay(day.date)}: ${day.uptime === null ? 'no data' : `${formatUptime(day.uptime)} up`}`
}

export function DayBars({ name, days }: { name: string; days: DayUptime[] }) {
  const [selected, setSelected] = useState<number | null>(null)

  if (days.length === 0) return null
  const shown = selected === null ? null : days[Math.min(selected, days.length - 1)]

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const last = days.length - 1
    const current = selected ?? last
    const next =
      event.key === 'ArrowLeft'
        ? Math.max(0, current - 1)
        : event.key === 'ArrowRight'
          ? Math.min(last, current + 1)
          : event.key === 'Home'
            ? 0
            : event.key === 'End'
              ? last
              : null
    if (next === null) return
    event.preventDefault()
    setSelected(next)
  }

  return (
    <div className="day-bars-wrap">
      <div
        className="day-bars"
        role="group"
        tabIndex={0}
        aria-label={`${name}, daily uptime. ${daysSummary(days)}. Use the left and right arrow keys to read each day.`}
        onKeyDown={onKeyDown}
        onFocus={() => setSelected((current) => current ?? days.length - 1)}
        onBlur={() => setSelected(null)}
      >
        {days.map((day, index) => (
          <span
            key={day.date}
            className={`day-bar ${dayLevel(day.uptime)}${index === selected ? ' selected' : ''}`}
            title={dayText(day)}
            onMouseEnter={() => setSelected(index)}
            onMouseLeave={() => setSelected(null)}
          />
        ))}
      </div>
      <div className="day-bars-legend">
        <span>{formatDay(days[0].date)}</span>
        <span className="day-readout" aria-live="polite">
          {shown ? dayText(shown) : ''}
        </span>
        <span>Today</span>
      </div>
    </div>
  )
}
