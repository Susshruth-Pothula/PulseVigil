import { act, fireEvent, render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { RegionCheckResult } from '../api/monitors.ts'
import { ResponseTimeChart } from './ResponseTimeChart.tsx'

function check(minute: number, status: 'UP' | 'DOWN', responseTimeMs: number, error: string | null = null, region = 'local'): RegionCheckResult {
  return {
    region,
    checkedAt: new Date(Date.parse('2026-11-29T12:00:00Z') + minute * 60_000).toISOString(),
    status,
    responseTimeMs,
    statusCode: status === 'UP' ? 200 : null,
    error,
  }
}

const results = [check(3, 'UP', 300), check(2, 'DOWN', 5000, 'Timed out after 5000 ms'), check(1, 'UP', 100), check(0, 'UP', 200)]

function chart() {
  return screen.getByRole('group', { name: /Response time chart for the last 4 checks/ })
}

function readout() {
  return screen.getByText(/: (up in|down, )|Hover over the chart/)
}

describe('ResponseTimeChart', () => {
  it('summarises the checks in text', () => {
    render(<ResponseTimeChart results={results} regions={['local']} />)

    expect(chart()).toHaveAccessibleDescription(/fastest 100 ms, average 200 ms, slowest 300 ms\. 1 of the last 4 checks were down\./)
  })

  it('can be read check by check with the keyboard', () => {
    render(<ResponseTimeChart results={results} regions={['local']} />)
    const group = chart()

    act(() => group.focus())
    expect(readout()).toHaveTextContent('up in 300 ms')

    fireEvent.keyDown(group, { key: 'ArrowLeft' })
    expect(readout()).toHaveTextContent('down, Timed out after 5000 ms')

    fireEvent.keyDown(group, { key: 'Home' })
    expect(readout()).toHaveTextContent('up in 200 ms')

    fireEvent.keyDown(group, { key: 'ArrowLeft' })
    expect(readout()).toHaveTextContent('up in 200 ms')

    fireEvent.keyDown(group, { key: 'ArrowRight' })
    expect(readout()).toHaveTextContent('up in 100 ms')

    fireEvent.keyDown(group, { key: 'End' })
    expect(readout()).toHaveTextContent('up in 300 ms')

    fireEvent.keyDown(group, { key: 'Escape' })
    expect(readout()).toHaveTextContent('Hover over the chart')
  })

  it('announces the selected check to screen readers', () => {
    render(<ResponseTimeChart results={results} regions={['local']} />)

    expect(readout()).toHaveAttribute('aria-live', 'polite')
    expect(chart()).toHaveAttribute('tabindex', '0')
  })

  it('reads the nearest check on hover', () => {
    render(<ResponseTimeChart results={results} regions={['local']} />)
    const svg = chart().querySelector('svg')!
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width: 640, height: 220, right: 640, bottom: 220, x: 0, y: 0, toJSON: () => ({}) })

    fireEvent.mouseMove(svg, { clientX: 0 })
    expect(readout()).toHaveTextContent('up in 200 ms')

    fireEvent.mouseMove(svg, { clientX: 640 })
    expect(readout()).toHaveTextContent('up in 300 ms')

    fireEvent.mouseLeave(svg)
    expect(readout()).toHaveTextContent('Hover over the chart')
  })

  it('draws every up check: a line before the down check, a dot for the lone one after it, and a down mark', () => {
    render(<ResponseTimeChart results={results} regions={['local']} />)
    const svg = chart().querySelector('svg')!

    expect(svg.querySelectorAll('path.response-line')).toHaveLength(1)
    expect(svg.querySelectorAll('circle.response-dot')).toHaveLength(1)
    expect(svg.querySelectorAll('rect.down-mark')).toHaveLength(1)
  })

  it('says so once when there are no checks yet, with nothing to focus', () => {
    const { container } = render(<ResponseTimeChart results={[]} regions={['local']} />)

    expect(screen.getByText('No checks yet. The chart fills in as checks come in.')).toBeInTheDocument()
    expect(screen.queryByRole('group')).not.toBeInTheDocument()
    expect(container.querySelectorAll('[tabindex]')).toHaveLength(0)
    expect(screen.getAllByText(/No checks yet/)).toHaveLength(1)
  })

  it('still describes the chart and reads by keyboard when every check failed', () => {
    const failed = [check(2, 'DOWN', 20, 'Connection refused'), check(1, 'DOWN', 18, 'Connection refused'), check(0, 'DOWN', 25, 'Timed out')]
    render(<ResponseTimeChart results={failed} regions={['local']} />)
    const group = screen.getByRole('group', { name: /last 3 checks/ })

    expect(group).toHaveAccessibleDescription(/None of the last 3 checks were up\./)

    act(() => group.focus())
    expect(readout()).toHaveTextContent('down, Connection refused')
    fireEvent.keyDown(group, { key: 'Home' })
    expect(readout()).toHaveTextContent('down, Timed out')
    const svg = group.querySelector('svg')!
    expect(svg.querySelectorAll('path.response-line')).toHaveLength(0)
    expect(svg.querySelectorAll('rect.down-mark')).toHaveLength(3)
    expect([...svg.querySelectorAll('.axis-label')].map((t) => t.textContent).slice(0, 3)).toEqual(['0 ms', '5 ms', '10 ms'])
  })

  it('names the region in the legend and for every check it reads out', () => {
    const both = [check(1, 'UP', 40, null, 'eu'), check(1, 'UP', 180, null, 'us'), check(0, 'UP', 60, null, 'eu'), check(0, 'DOWN', 5, 'Timed out', 'us')]
    render(<ResponseTimeChart results={both} regions={['eu', 'us', 'never-checked']} />)
    const legend = screen.getByRole('list', { name: 'Regions in the chart' })
    const items = within(legend).getAllByRole('listitem')
    expect(items.map((item) => item.textContent?.trim())).toEqual([
      'eu 50 ms average',
      'us 180 ms average',
      'Failed check, one row per region',
    ])

    const group = chart()
    expect(items[0].querySelector('.region-swatch')).toHaveClass('region-1')
    expect(group.querySelector('[data-region="eu"]')).toHaveClass('region-1')
    expect(items[1].querySelector('.region-swatch')).toHaveClass('region-2')
    expect(group.querySelector('[data-region="us"]')).toHaveClass('region-2')

    act(() => group.focus())
    fireEvent.keyDown(group, { key: 'Home' })
    const first = readout().textContent
    fireEvent.keyDown(group, { key: 'ArrowRight' })
    const second = readout().textContent
    expect([first, second].map((text) => text?.replace(/, .*?: /, ': ')).sort()).toEqual(['eu: up in 60 ms', 'us: down, Timed out'])
  })
})
