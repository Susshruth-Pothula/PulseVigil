import type { Monitor, MonitorInput, MonitorType } from '../api/monitors.ts'
import { formatInterval } from './status.ts'

export type FormValues = {
  name: string
  type: MonitorType
  target: string
  intervalSeconds: number
  timeoutMs: string
  expectedStatus: string
  enabled: boolean
  onStatusPage: boolean
}

export type FormErrors = Partial<Record<keyof FormValues, string>>

export const LIMITS = {
  nameMax: 100,
  targetMax: 2048,
  intervalMin: 30,
  intervalMax: 86_400,
  timeoutMin: 100,
  timeoutMax: 60_000,
  statusMin: 100,
  statusMax: 599,
}

export const MONITOR_TYPES: MonitorType[] = ['HTTP', 'TLS', 'DNS', 'TCP']

export const TARGET_HELP: Record<MonitorType, { placeholder: string; hint: string }> = {
  HTTP: { placeholder: 'https://example.com/health', hint: 'Full URL starting with http:// or https://' },
  TLS: { placeholder: 'example.com', hint: 'Host, optionally with a port (example.com:8443). Checks the certificate.' },
  DNS: { placeholder: 'example.com', hint: 'Hostname to resolve' },
  TCP: { placeholder: 'db.example.com:5432', hint: 'Host and port, like host:5432' },
}

export const INTERVAL_PRESETS = [30, 60, 300, 900, 1800, 3600]

export function intervalOptions(current: number): { seconds: number; label: string }[] {
  const all = INTERVAL_PRESETS.includes(current) ? INTERVAL_PRESETS : [...INTERVAL_PRESETS, current].sort((a, b) => a - b)
  return all.map((seconds) => ({ seconds, label: formatInterval(seconds) }))
}

export function emptyValues(): FormValues {
  return { name: '', type: 'HTTP', target: '', intervalSeconds: 60, timeoutMs: '5000', expectedStatus: '', enabled: true, onStatusPage: false }
}

export function valuesFrom(monitor: Monitor): FormValues {
  return {
    name: monitor.name,
    type: monitor.type,
    target: monitor.target,
    intervalSeconds: monitor.intervalSeconds,
    timeoutMs: String(monitor.timeoutMs),
    expectedStatus: monitor.expectedStatus === null ? '' : String(monitor.expectedStatus),
    enabled: monitor.enabled,
    onStatusPage: monitor.onStatusPage,
  }
}

const WHOLE_NUMBER = /^\d+$/

function inRange(value: number, min: number, max: number): boolean {
  return Number.isInteger(value) && value >= min && value <= max
}

function targetError(type: MonitorType, target: string): string | undefined {
  if (/\s/.test(target)) return "Target can't contain spaces"
  if (type === 'HTTP' && !/^https?:\/\/[^/]+/i.test(target)) return 'Enter a URL starting with http:// or https://'
  if (type === 'TCP') {
    const match = /^(\[[^\]]+\]|[^:]+):(\d+)$/.exec(target)
    if (!match || !inRange(Number(match[2]), 1, 65_535)) return 'Enter host:port, with a port from 1 to 65535'
  }
  return undefined
}

export function validate(values: FormValues): FormErrors {
  const errors: FormErrors = {}
  const name = values.name.trim()
  const target = values.target.trim()

  if (!name) errors.name = 'Enter a name'
  else if (name.length > LIMITS.nameMax) errors.name = `Use at most ${LIMITS.nameMax} characters`

  if (!target) errors.target = 'Enter a target'
  else if (target.length > LIMITS.targetMax) errors.target = `Use at most ${LIMITS.targetMax} characters`
  else errors.target = targetError(values.type, target)

  if (!inRange(values.intervalSeconds, LIMITS.intervalMin, LIMITS.intervalMax)) {
    errors.intervalSeconds = 'Choose between 30 seconds and 24 hours'
  }

  const timeout = values.timeoutMs.trim()
  if (!WHOLE_NUMBER.test(timeout) || !inRange(Number(timeout), LIMITS.timeoutMin, LIMITS.timeoutMax)) {
    errors.timeoutMs = `Enter a whole number from ${LIMITS.timeoutMin} to ${LIMITS.timeoutMax}`
  }

  const status = values.expectedStatus.trim()
  if (values.type === 'HTTP' && status !== '') {
    if (!WHOLE_NUMBER.test(status) || !inRange(Number(status), LIMITS.statusMin, LIMITS.statusMax)) {
      errors.expectedStatus = `Enter a status code from ${LIMITS.statusMin} to ${LIMITS.statusMax}, or leave it empty`
    }
  }

  for (const key of Object.keys(errors) as (keyof FormValues)[]) {
    if (errors[key] === undefined) delete errors[key]
  }
  return errors
}

export function toInput(values: FormValues): MonitorInput {
  const input: MonitorInput = {
    name: values.name.trim(),
    type: values.type,
    target: values.target.trim(),
    intervalSeconds: values.intervalSeconds,
    timeoutMs: Number(values.timeoutMs.trim()),
    enabled: values.enabled,
    onStatusPage: values.onStatusPage,
  }
  const status = values.expectedStatus.trim()
  if (values.type === 'HTTP' && status !== '') {
    input.expectedStatus = Number(status)
  }
  return input
}
