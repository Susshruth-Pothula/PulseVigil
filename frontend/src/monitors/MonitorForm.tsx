import { useId, useState, type FormEvent, type ReactNode } from 'react'
import { ApiError } from '../api/client.ts'
import type { MonitorInput, MonitorType } from '../api/monitors.ts'
import {
  intervalOptions,
  MONITOR_TYPES,
  TARGET_HELP,
  toInput,
  validate,
  type FormErrors,
  type FormValues,
} from './formRules.ts'

type Props = {
  initial: FormValues
  submitLabel: string
  onSubmit: (input: MonitorInput) => Promise<void>
  onCancel: () => void
}

const FIELDS = new Set<string>(['name', 'type', 'target', 'intervalSeconds', 'timeoutMs', 'expectedStatus', 'enabled', 'onStatusPage'])

function messageFor(error: unknown): string {
  if (error instanceof ApiError && error.status === 403) return "You don't have permission to change monitors."
  return error instanceof Error ? error.message : 'Something went wrong. Try again.'
}

type ControlProps = { id: string; 'aria-describedby'?: string; 'aria-invalid': boolean }

function Field(props: { label: string; hint?: string; error?: string; children: (control: ControlProps) => ReactNode }) {
  const id = useId()
  const hintId = `${id}-hint`
  const errorId = `${id}-error`
  const describedBy = [props.hint ? hintId : null, props.error ? errorId : null].filter(Boolean).join(' ') || undefined

  return (
    <div className="field">
      <label htmlFor={id}>{props.label}</label>
      {props.children({ id, 'aria-describedby': describedBy, 'aria-invalid': Boolean(props.error) })}
      {props.hint && (
        <span id={hintId} className="field-hint">
          {props.hint}
        </span>
      )}
      {props.error && (
        <span id={errorId} className="field-error">
          {props.error}
        </span>
      )}
    </div>
  )
}

export function MonitorForm({ initial, submitLabel, onSubmit, onCancel }: Props) {
  const [values, setValues] = useState<FormValues>(initial)
  const publicHintId = useId()
  const [errors, setErrors] = useState<FormErrors>({})
  const [formError, setFormError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  function set<K extends keyof FormValues>(key: K, value: FormValues[K]) {
    setValues((v) => ({ ...v, [key]: value }))
    setErrors((e) => ({ ...e, [key]: undefined }))
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const found = validate(values)
    setErrors(found)
    setFormError(null)
    if (Object.keys(found).length > 0) return

    setSaving(true)
    try {
      await onSubmit(toInput(values))
    } catch (error) {
      const fromServer: FormErrors = {}
      if (error instanceof ApiError) {
        for (const [field, message] of Object.entries(error.fieldErrors)) {
          if (FIELDS.has(field)) fromServer[field as keyof FormValues] = message
        }
      }
      setErrors(fromServer)
      if (Object.keys(fromServer).length === 0) setFormError(messageFor(error))
      setSaving(false)
    }
  }

  const help = TARGET_HELP[values.type]

  return (
    <form className="monitor-form" onSubmit={handleSubmit} noValidate>
      {formError && (
        <p className="form-error" role="alert">
          {formError}
        </p>
      )}

      <Field label="Name" error={errors.name}>
        {(control) => <input {...control} name="name" value={values.name} onChange={(e) => set('name', e.target.value)} />}
      </Field>

      <Field label="Type" error={errors.type}>
        {(control) => (
          <select {...control} name="type" value={values.type} onChange={(e) => set('type', e.target.value as MonitorType)}>
            {MONITOR_TYPES.map((type) => (
              <option key={type} value={type}>
                {type}
              </option>
            ))}
          </select>
        )}
      </Field>

      <Field label="Target" hint={help.hint} error={errors.target}>
        {(control) => (
          <input
            {...control}
            name="target"
            value={values.target}
            placeholder={help.placeholder}
            onChange={(e) => set('target', e.target.value)}
          />
        )}
      </Field>

      <div className="field-row">
        <Field label="Check every" error={errors.intervalSeconds}>
          {(control) => (
            <select
              {...control}
              name="intervalSeconds"
              value={values.intervalSeconds}
              onChange={(e) => set('intervalSeconds', Number(e.target.value))}
            >
              {intervalOptions(values.intervalSeconds).map((option) => (
                <option key={option.seconds} value={option.seconds}>
                  {option.label}
                </option>
              ))}
            </select>
          )}
        </Field>

        <Field label="Timeout (ms)" error={errors.timeoutMs}>
          {(control) => (
            <input
              {...control}
              name="timeoutMs"
              inputMode="numeric"
              value={values.timeoutMs}
              onChange={(e) => set('timeoutMs', e.target.value)}
            />
          )}
        </Field>
      </div>

      {values.type === 'HTTP' && (
        <Field label="Expected status code" hint="Leave empty to accept any 2xx or 3xx response" error={errors.expectedStatus}>
          {(control) => (
            <input
              {...control}
              name="expectedStatus"
              inputMode="numeric"
              placeholder="Any 2xx or 3xx"
              value={values.expectedStatus}
              onChange={(e) => set('expectedStatus', e.target.value)}
            />
          )}
        </Field>
      )}

      <label className="checkbox-field">
        <input type="checkbox" name="enabled" checked={values.enabled} onChange={(e) => set('enabled', e.target.checked)} />
        <span>Active (untick to pause checks)</span>
      </label>

      <div className="checkbox-field with-hint">
        <label>
          <input
            type="checkbox"
            name="onStatusPage"
            checked={values.onStatusPage}
            aria-describedby={`${publicHintId}`}
            onChange={(e) => set('onStatusPage', e.target.checked)}
          />
          <span>Show on the public status page</span>
        </label>
        <span id={publicHintId} className="field-hint">
          Its name, status, uptime, incident times and the titles and times of its maintenance windows become public.
        </span>
      </div>

      <div className="form-actions">
        <button type="submit" className="button primary" disabled={saving}>
          {saving ? 'Saving...' : submitLabel}
        </button>
        <button type="button" className="button ghost" onClick={onCancel} disabled={saving}>
          Cancel
        </button>
      </div>
    </form>
  )
}
