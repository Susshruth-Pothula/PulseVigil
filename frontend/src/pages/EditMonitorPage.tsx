import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError, isAbortError } from '../api/client.ts'
import { getMonitor, updateMonitor, type Monitor } from '../api/monitors.ts'
import { valuesFrom } from '../monitors/formRules.ts'
import { MonitorForm } from '../monitors/MonitorForm.tsx'

type LoadState =
  | { kind: 'loading' }
  | { kind: 'loaded'; monitor: Monitor }
  | { kind: 'not-found' }
  | { kind: 'error'; message: string }

export function EditMonitorPage() {
  const navigate = useNavigate()
  const params = useParams()
  const id = Number(params.id)
  const validId = Number.isInteger(id) && id > 0

  const [state, setState] = useState<LoadState>({ kind: 'loading' })
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (!validId) return
    const controller = new AbortController()
    getMonitor(id, controller.signal)
      .then((monitor) => setState({ kind: 'loaded', monitor }))
      .catch((error) => {
        if (controller.signal.aborted || isAbortError(error)) return
        if (error instanceof ApiError && error.status === 404) setState({ kind: 'not-found' })
        else setState({ kind: 'error', message: error instanceof Error ? error.message : 'Something went wrong.' })
      })
    return () => controller.abort()
  }, [id, validId, attempt])

  if (!validId || state.kind === 'not-found') {
    return (
      <>
        <h1>Monitor not found</h1>
        <p className="muted">
          It may have been deleted. <Link to="/">Back to monitors</Link>
        </p>
      </>
    )
  }

  if (state.kind === 'loading') {
    return (
      <>
        <h1>Edit monitor</h1>
        <p className="muted">Loading...</p>
      </>
    )
  }

  if (state.kind === 'error') {
    return (
      <>
        <h1>Edit monitor</h1>
        <div className="load-error" role="alert">
          <p>Couldn't load this monitor. {state.message}</p>
          <button
            type="button"
            className="button ghost"
            onClick={() => {
              setState({ kind: 'loading' })
              setAttempt((n) => n + 1)
            }}
          >
            Try again
          </button>
        </div>
      </>
    )
  }

  return (
    <>
      <h1>Edit monitor</h1>
      <p className="muted page-intro">{state.monitor.name}</p>
      <MonitorForm
        initial={valuesFrom(state.monitor)}
        submitLabel="Save changes"
        onSubmit={async (input) => {
          await updateMonitor(id, input)
          navigate('/')
        }}
        onCancel={() => navigate('/')}
      />
    </>
  )
}
