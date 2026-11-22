import { render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import App from './App.tsx'

function mockFetch(answer: () => Promise<Response>) {
  const fetchMock = vi.fn(answer)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

afterEach(() => {
  vi.unstubAllGlobals()
})

it('asks the backend health endpoint and shows UP', async () => {
  const fetchMock = mockFetch(async () => Response.json({ status: 'UP' }))

  render(<App />)

  expect(await screen.findByText('Backend: UP')).toBeInTheDocument()
  expect(fetchMock).toHaveBeenCalledWith('/actuator/health', expect.anything())
})

it('shows DOWN when Spring reports a problem', async () => {
  mockFetch(async () => Response.json({ status: 'DOWN' }, { status: 503 }))

  render(<App />)

  expect(await screen.findByText('Backend: DOWN')).toBeInTheDocument()
})

it('shows unreachable when the request fails', async () => {
  mockFetch(async () => {
    throw new TypeError('Failed to fetch')
  })

  render(<App />)

  expect(await screen.findByText('Backend: unreachable')).toBeInTheDocument()
})

it('shows unreachable when the answer is not from Spring', async () => {
  // what the dev proxy sends back when the backend isn't running
  mockFetch(async () => new Response('', { status: 502 }))

  render(<App />)

  expect(await screen.findByText('Backend: unreachable')).toBeInTheDocument()
})
