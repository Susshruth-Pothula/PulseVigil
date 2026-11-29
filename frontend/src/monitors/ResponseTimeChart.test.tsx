import { act, fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { CheckResult } from '../api/monitors.ts'
import { ResponseTimeChart } from './ResponseTimeChart.tsx'

function check(minute: number, status: 'UP' | 'DOWN', responseTimeMs: number, error: string | null = null): CheckResult {
  return {
    checkedAt: new Date(Date.parse('2026-11-29T12:00:00Z') + minute * 60_000).toISOString(),
    status,
    responseTimeMs,
    statusCode: status === 'UP' ? 200 : null,
    error,
  }
}

// newest first, like the API
const results = [check(3, 'UP', 300), check(2, 'DOWN', 5000, 'Timed out after 5000 ms'), check(1, 'UP', 100), check(0, 'UP', 200)]

function chart() {
  return screen.getByRole('group', { name: /Response time chart for the last 4 checks/ })
}

function readout() {
  return screen.getByText(/· (Up|Down)|Hover over the chart/)
}

describe('ResponseTimeChart', () => {
  it('summarises the checks in text', () => {
    render(<ResponseTimeChart results={results} />)

    expect(chart()).toHaveAccessibleDescription(/fastest 100 ms, average 200 ms, slowest 300 ms\. 1 of the last 4 checks were down\./)
  })

  it('can be read check by check with the keyboard', () => {
    render(<ResponseTimeChart results={results} />)
    const group = chart()

    act(() => group.focus())
    // focusing starts at the newest check
    expect(readout()).toHaveTextContent('Up · 300 ms')

    fireEvent.keyDown(group, { key: 'ArrowLeft' })
    expect(readout()).toHaveTextContent('Down · Timed out after 5000 ms')

    fireEvent.keyDown(group, { key: 'Home' })
    expect(readout()).toHaveTextContent('Up · 200 ms')

    fireEvent.keyDown(group, { key: 'ArrowLeft' })
    expect(readout()).toHaveTextContent('Up · 200 ms') // already at the oldest

    fireEvent.keyDown(group, { key: 'ArrowRight' })
    expect(readout()).toHaveTextContent('Up · 100 ms')

    fireEvent.keyDown(group, { key: 'End' })
    expect(readout()).toHaveTextContent('Up · 300 ms')

    fireEvent.keyDown(group, { key: 'Escape' })
    expect(readout()).toHaveTextContent('Hover over the chart')
  })

  it('announces the selected check to screen readers', () => {
    render(<ResponseTimeChart results={results} />)

    expect(readout()).toHaveAttribute('aria-live', 'polite')
    expect(chart()).toHaveAttribute('tabindex', '0')
  })

  it('reads the nearest check on hover', () => {
    render(<ResponseTimeChart results={results} />)
    const svg = chart().querySelector('svg')!
    // jsdom has no layout, so give the chart a size: 640 px wide starting at 0
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width: 640, height: 220, right: 640, bottom: 220, x: 0, y: 0, toJSON: () => ({}) })

    fireEvent.mouseMove(svg, { clientX: 0 })
    expect(readout()).toHaveTextContent('Up · 200 ms')

    fireEvent.mouseMove(svg, { clientX: 640 })
    expect(readout()).toHaveTextContent('Up · 300 ms')

    fireEvent.mouseLeave(svg)
    expect(readout()).toHaveTextContent('Hover over the chart')
  })

  it('draws every up check: a line before the down check, a dot for the lone one after it, and a down mark', () => {
    render(<ResponseTimeChart results={results} />)
    const svg = chart().querySelector('svg')!

    // oldest first: up, up, DOWN, up
    expect(svg.querySelectorAll('path.response-line')).toHaveLength(1)
    expect(svg.querySelectorAll('circle.response-dot')).toHaveLength(1)
    expect(svg.querySelectorAll('rect.down-mark')).toHaveLength(1)
  })

  it('says so once when there are no checks yet, with nothing to focus', () => {
    const { container } = render(<ResponseTimeChart results={[]} />)

    expect(screen.getByText('No checks yet. The chart fills in as checks come in.')).toBeInTheDocument()
    expect(screen.queryByRole('group')).not.toBeInTheDocument()
    expect(container.querySelectorAll('[tabindex]')).toHaveLength(0)
    expect(screen.getAllByText(/No checks yet/)).toHaveLength(1)
  })

  it('still describes the chart and reads by keyboard when every check failed', () => {
    const failed = [check(2, 'DOWN', 20, 'Connection refused'), check(1, 'DOWN', 18, 'Connection refused'), check(0, 'DOWN', 25, 'Timed out')]
    render(<ResponseTimeChart results={failed} />)
    const group = screen.getByRole('group', { name: /last 3 checks/ })

    expect(group).toHaveAccessibleDescription(/None of the last 3 checks were up\./)

    act(() => group.focus())
    expect(readout()).toHaveTextContent('Down · Connection refused')
    fireEvent.keyDown(group, { key: 'Home' })
    expect(readout()).toHaveTextContent('Down · Timed out')
    // no line, three down marks, and a readable axis
    const svg = group.querySelector('svg')!
    expect(svg.querySelectorAll('path.response-line')).toHaveLength(0)
    expect(svg.querySelectorAll('rect.down-mark')).toHaveLength(3)
    expect([...svg.querySelectorAll('.axis-label')].map((t) => t.textContent).slice(0, 3)).toEqual(['0 ms', '5 ms', '10 ms'])
  })
})
