import { Link, NavLink, Outlet } from 'react-router'
import { useAuth } from '../auth/context.ts'
import { LiveBadge } from '../live/LiveBadge.tsx'
import { Logo } from './Logo.tsx'

// The shell around every logged-in page: sidebar on the left, page content on the right.
export function AppLayout() {
  const { user, logout } = useAuth()
  const isAdmin = user?.roles.includes('ADMIN') ?? false

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <Logo />
        {isAdmin && (
          <Link to="/monitors/new" className="button primary new-monitor">
            + New monitor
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
          <div className="current-user">
            <span className="username">{user?.username}</span>
            {user?.roles.map((role) => (
              <span key={role} className="role-badge">
                {role}
              </span>
            ))}
          </div>
          <button type="button" className="button ghost" onClick={logout}>
            Log out
          </button>
        </div>
      </aside>
      <main className="page">
        <Outlet />
      </main>
    </div>
  )
}
