import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { useAuth } from '../auth/context.ts'
import { LiveBadge } from '../live/LiveBadge.tsx'
import { overviewOf } from '../monitors/verdict.ts'
import { useQuorum } from '../quorum/context.ts'
import { QuorumProvider } from '../quorum/QuorumProvider.tsx'
import { Logo } from './Logo.tsx'

export function AppLayout() {
  const { user } = useAuth()
  return (
    <QuorumProvider key={user?.username ?? 'guest'}>
      <Shell />
    </QuorumProvider>
  )
}

function Shell() {
  const { user, logout } = useAuth()
  const location = useLocation()
  const { snapshot } = useQuorum()
  const overview = snapshot && overviewOf(snapshot)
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
            Monitors {overview && <span className="num">{overview.total}</span>}
          </NavLink>
          <NavLink to="/incidents" className="nav-link">
            Incidents{' '}
            {overview !== null && overview.openIncidents > 0 && (
              <span className="num hot">{overview.openIncidents} open</span>
            )}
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
        <Outlet />
      </main>
    </div>
  )
}
