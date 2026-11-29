import { useNavigate } from 'react-router'
import { createMonitor } from '../api/monitors.ts'
import { emptyValues } from '../monitors/formRules.ts'
import { MonitorForm } from '../monitors/MonitorForm.tsx'

export function NewMonitorPage() {
  const navigate = useNavigate()

  return (
    <>
      <h1>New monitor</h1>
      <p className="muted page-intro">PulseVigil starts checking it within a few seconds of saving.</p>
      <MonitorForm
        initial={emptyValues()}
        submitLabel="Create monitor"
        onSubmit={async (input) => {
          await createMonitor(input)
          navigate('/')
        }}
        onCancel={() => navigate('/')}
      />
    </>
  )
}
