import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { useAuth } from '../auth/context.ts'
import { LiveBadge } from '../live/LiveBadge.tsx'
import { Logo } from './Logo.tsx'

export function AppLayout() {
  const { user, logout } = useAuth()
  const location = useLocation()
  const isAdmin = user?.roles.includes('ADMIN') ?? false

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <Link to="/" className="brand" aria-label="PulseVigil home">
          <Logo />
        </Link>
        {isAdmin && (
          <Link to="/monitors/new" className="button primary new-monitor">
            New monitor
          </Link>
        )}
        <nav className="sidebar-nav" aria-label="Main">
          <NavLink to="/" end className="nav-link">
            Monitors
          </NavLink>
          <NavLink to="/incidents" className="nav-link">
            Incidents
          </NavLink>
          <NavLink to="/status" className="nav-link">
            Status page
          </NavLink>
        </nav>
        <div className="sidebar-footer">
          <LiveBadge />
          {user ? (
            <>
              <p className="current-user">
                <span className="muted">Signed in as</span> <span className="username">{user.username}</span>
                {user.roles.map((role) => (
                  <span key={role} className="role-badge">
                    {role}
                  </span>
                ))}
              </p>
              <button type="button" className="button ghost" onClick={logout}>
                Log out
              </button>
            </>
          ) : (
            <>
              <p className="current-user muted">Viewing read only</p>
              <Link
                to="/login"
                state={{ from: location.pathname + location.search }}
                className="button ghost sidebar-login"
              >
                Log in
              </Link>
            </>
          )}
        </div>
      </aside>
      <main className="page">
        <Outlet key={user?.username ?? 'guest'} />
      </main>
    </div>
  )
}
