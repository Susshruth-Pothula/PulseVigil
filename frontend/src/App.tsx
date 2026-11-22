import { useEffect, useState } from 'react'
import './App.css'

type BackendStatus = 'checking' | 'up' | 'down' | 'unreachable'

const labels: Record<BackendStatus, string> = {
  checking: 'checking...',
  up: 'UP',
  down: 'DOWN',
  unreachable: 'unreachable',
}

// Placeholder page for now. It only shows that the frontend can reach the backend.
function App() {
  const [status, setStatus] = useState<BackendStatus>('checking')

  useEffect(() => {
    const controller = new AbortController()

    fetch('/actuator/health', { signal: controller.signal })
      .then(async (response) => {
        // Spring answers 503 with {"status":"DOWN"} when something it needs (like the database) is down.
        // No JSON at all means the request never reached Spring, e.g. the dev proxy couldn't connect.
        const body = (await response.json().catch(() => null)) as { status?: string } | null
        if (!body?.status) {
          setStatus('unreachable')
        } else {
          setStatus(body.status === 'UP' ? 'up' : 'down')
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setStatus('unreachable')
        }
      })

    return () => controller.abort()
  }, [])

  return (
    <main className="app">
      <h1>PulseVigil</h1>
      <p className={`backend-status ${status}`}>Backend: {labels[status]}</p>
    </main>
  )
}

export default App
