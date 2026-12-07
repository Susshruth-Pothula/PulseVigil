import { useState, type FormEvent } from 'react'
import { Link, Navigate, useLocation, useNavigate } from 'react-router'
import { useAuth } from '../auth/context.ts'
import { Logo } from '../layout/Logo.tsx'

type FieldErrors = { username?: string; password?: string }

export function LoginPage() {
  const { user, loading, sessionExpired, login } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const from = (location.state as { from?: string } | null)?.from ?? '/'

  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({})
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  if (!loading && user) {
    return <Navigate to={from} replace />
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const errors: FieldErrors = {}
    if (!username.trim()) errors.username = 'Enter your username'
    if (!password) errors.password = 'Enter your password'
    setFieldErrors(errors)
    if (errors.username || errors.password) {
      return
    }

    setError(null)
    setSubmitting(true)
    try {
      await login(username, password)
      navigate(from, { replace: true })
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Something went wrong. Try again.')
      setSubmitting(false)
    }
  }

  return (
    <main className="login-screen">
      <form className="login-card" onSubmit={handleSubmit} noValidate>
        <Logo />
        <h1>Log in</h1>

        {sessionExpired && !error && (
          <p className="notice" role="status">
            Your session expired. Log in again.
          </p>
        )}
        {error && (
          <p className="form-error" role="alert">
            {error}
          </p>
        )}

        <label className="field">
          <span>Username</span>
          <input
            name="username"
            autoComplete="username"
            value={username}
            onChange={(e) => {
              setUsername(e.target.value)
              setFieldErrors((f) => ({ ...f, username: undefined }))
            }}
            aria-invalid={Boolean(fieldErrors.username)}
          />
          {fieldErrors.username && <span className="field-error">{fieldErrors.username}</span>}
        </label>

        <label className="field">
          <span>Password</span>
          <input
            name="password"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => {
              setPassword(e.target.value)
              setFieldErrors((f) => ({ ...f, password: undefined }))
            }}
            aria-invalid={Boolean(fieldErrors.password)}
          />
          {fieldErrors.password && <span className="field-error">{fieldErrors.password}</span>}
        </label>

        <button type="submit" className="button primary" disabled={submitting}>
          {submitting ? 'Logging in...' : 'Log in'}
        </button>
        <Link to="/status" className="login-status-link">
          View status
        </Link>
      </form>
    </main>
  )
}
