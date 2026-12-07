import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import App from '../App.tsx'
import type { Monitor } from '../api/monitors.ts'
import { inMinutes, mockApi, saveSession } from '../test/mockApi.ts'

const admin = { username: 'admin', roles: ['ADMIN'] }
const viewer = { username: 'viewer1', roles: ['VIEWER'] }

const saved: Monitor = {
  id: 7,
  name: 'Shop',
  type: 'HTTP',
  target: 'https://shop.example.com',
  intervalSeconds: 120,
  timeoutMs: 3000,
  expectedStatus: 200,
  enabled: true,
  createdAt: '2026-11-28T10:00:00Z',
  updatedAt: '2026-11-28T10:00:00Z',
  onStatusPage: false,
  inMaintenance: false,
}

function renderAt(path: string) {
  saveSession('t', inMinutes(30))
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

function type(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } })
}

function sentBody(fetchMock: ReturnType<typeof mockApi>, key: string): unknown {
  const call = fetchMock.mock.calls.find(([url, init]) => `${init?.method ?? 'GET'} ${url}` === key)
  return call ? JSON.parse(call[1]?.body as string) : undefined
}

describe('creating a monitor', () => {
  it('sends the form and goes back to the list', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'POST /api/monitors': () => Response.json({ ...saved, id: 8 }, { status: 201 }),
      'GET /api/monitors': () => Response.json([]),
    })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    type('Name', '  Shop  ')
    type('Target', 'https://shop.example.com')
    type('Check every', '300')
    type('Expected status code', '204')
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    expect(await screen.findByRole('heading', { name: 'Monitors' })).toBeInTheDocument()
    expect(sentBody(fetchMock, 'POST /api/monitors')).toEqual({
      name: 'Shop',
      type: 'HTTP',
      target: 'https://shop.example.com',
      intervalSeconds: 300,
      timeoutMs: 5000,
      expectedStatus: 204,
      enabled: true,
      onStatusPage: false,
    })
  })

  it("leaves the expected status out for TCP and doesn't show the field", async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'POST /api/monitors': () => Response.json({ ...saved, id: 9 }, { status: 201 }),
      'GET /api/monitors': () => Response.json([]),
    })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    type('Expected status code', '200')
    type('Type', 'TCP')
    expect(screen.queryByLabelText('Expected status code')).not.toBeInTheDocument()
    expect(screen.getByLabelText('Target')).toHaveAttribute('placeholder', 'db.example.com:5432')
    expect(screen.getByLabelText('Target')).toHaveAccessibleDescription('Host and port, like host:5432')

    type('Name', 'Database')
    type('Target', 'db.example.com:5432')
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    await screen.findByRole('heading', { name: 'Monitors' })
    const body = sentBody(fetchMock, 'POST /api/monitors') as Record<string, unknown>
    expect(body.type).toBe('TCP')
    expect('expectedStatus' in body).toBe(false)
  })

  it('shows its own errors and sends nothing', async () => {
    const fetchMock = mockApi({ 'GET /api/auth/me': () => Response.json(admin) })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    type('Target', 'example.com')
    type('Timeout (ms)', '50')
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    expect(screen.getByText('Enter a name')).toBeInTheDocument()
    expect(screen.getByText('Enter a URL starting with http:// or https://')).toBeInTheDocument()
    expect(screen.getByText('Enter a whole number from 100 to 60000')).toBeInTheDocument()
    expect(fetchMock.mock.calls.filter(([url]) => url === '/api/monitors')).toHaveLength(0)
  })

  it('puts the backend field errors next to the fields', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'POST /api/monitors': () =>
        Response.json(
          { detail: 'Request validation failed', errors: { name: 'name is already used' } },
          { status: 400 },
        ),
    })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    type('Name', 'Shop')
    type('Target', 'https://shop.example.com')
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    expect(await screen.findByText('name is already used')).toBeInTheDocument()
    expect(screen.getByLabelText('Name')).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByRole('button', { name: 'Create monitor' })).toBeEnabled()
  })

  it('explains a 403 at the top of the form', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'POST /api/monitors': () => new Response(null, { status: 403 }),
    })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    type('Name', 'Shop')
    type('Target', 'https://shop.example.com')
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to change monitors.")
  })

  it('disables the button while saving', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'POST /api/monitors': () => new Promise<Response>(() => {}),
    })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    type('Name', 'Shop')
    type('Target', 'https://shop.example.com')
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    expect(await screen.findByRole('button', { name: 'Saving...' })).toBeDisabled()
  })
})

describe('editing a monitor', () => {
  it('fills in the saved values, keeps a custom interval and sends every field', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(saved),
      'PUT /api/monitors/7': () => Response.json(saved),
      'GET /api/monitors': () => Response.json([]),
    })
    renderAt('/monitors/7/edit')

    expect(await screen.findByLabelText('Name')).toHaveValue('Shop')
    expect(screen.getByLabelText('Check every')).toHaveValue('120')
    expect(screen.getByRole('option', { name: '2 min' })).toBeInTheDocument()
    expect(screen.getByLabelText('Expected status code')).toHaveValue('200')

    type('Name', 'Shop front')
    fireEvent.click(screen.getByLabelText('Active (untick to pause checks)'))
    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }))

    await screen.findByRole('heading', { name: 'Monitors' })
    expect(sentBody(fetchMock, 'PUT /api/monitors/7')).toEqual({
      name: 'Shop front',
      type: 'HTTP',
      target: 'https://shop.example.com',
      intervalSeconds: 120,
      timeoutMs: 3000,
      expectedStatus: 200,
      enabled: false,
      onStatusPage: false,
    })
  })

  it('says so when the monitor does not exist', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/99': () => Response.json({ detail: 'Monitor 99 not found' }, { status: 404 }),
    })
    renderAt('/monitors/99/edit')

    expect(await screen.findByRole('heading', { name: 'Monitor not found' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Back to monitors' })).toBeInTheDocument()
  })
})

describe('roles', () => {
  it('shows New monitor and Edit to admins', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([saved]),
      'GET /api/monitors/7/results?limit=30': () => Response.json([]),
    })
    renderAt('/')

    expect(await screen.findByRole('link', { name: 'Edit Shop' })).toHaveAttribute('href', '/monitors/7/edit')
    expect(screen.getByRole('link', { name: '+ New monitor' })).toHaveAttribute('href', '/monitors/new')
  })

  it('hides them from viewers', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([saved]),
      'GET /api/monitors/7/results?limit=30': () => Response.json([]),
    })
    renderAt('/')

    await screen.findByText('Shop')
    expect(screen.queryByRole('link', { name: 'Edit Shop' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '+ New monitor' })).not.toBeInTheDocument()
  })

  it('sends viewers who open the form back to the list', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([]),
    })
    renderAt('/monitors/new')

    // wait for the list's final, loaded state rather than a heading that exists while it loads
    expect(await screen.findByText('No monitors yet')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Monitors' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'New monitor' })).not.toBeInTheDocument()
  })
})

describe('the public status page checkbox', () => {
  it('starts unticked, explains what becomes public and sends the choice', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'POST /api/monitors': () => Response.json({ ...saved, id: 8, onStatusPage: true }, { status: 201 }),
      'GET /api/monitors': () => Response.json([]),
    })
    renderAt('/monitors/new')
    await screen.findByRole('heading', { name: 'New monitor' })

    const box = screen.getByRole('checkbox', { name: 'Show on the public status page' })
    expect(box).not.toBeChecked()
    expect(box).toHaveAccessibleDescription(
      'Its name, status, uptime, incident times and the titles and times of its maintenance windows become public.',
    )

    type('Name', 'Shop')
    type('Target', 'https://shop.example.com')
    fireEvent.click(box)
    fireEvent.click(screen.getByRole('button', { name: 'Create monitor' }))

    await screen.findByRole('heading', { name: 'Monitors' })
    expect(sentBody(fetchMock, 'POST /api/monitors')).toMatchObject({ onStatusPage: true })
  })

  it('keeps a public monitor public when it is edited', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json({ ...saved, onStatusPage: true }),
      'PUT /api/monitors/7': () => Response.json({ ...saved, onStatusPage: true }),
      'GET /api/monitors': () => Response.json([]),
    })
    renderAt('/monitors/7/edit')

    expect(await screen.findByRole('checkbox', { name: 'Show on the public status page' })).toBeChecked()
    type('Name', 'Shop front')
    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }))

    await screen.findByRole('heading', { name: 'Monitors' })
    expect(sentBody(fetchMock, 'PUT /api/monitors/7')).toMatchObject({ name: 'Shop front', onStatusPage: true })
  })
})
