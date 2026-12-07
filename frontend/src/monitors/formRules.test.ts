import { describe, expect, it } from 'vitest'
import type { Monitor } from '../api/monitors.ts'
import { emptyValues, intervalOptions, toInput, validate, valuesFrom, type FormValues } from './formRules.ts'

function form(overrides: Partial<FormValues> = {}): FormValues {
  return { ...emptyValues(), name: 'API', target: 'https://example.com', ...overrides }
}

describe('validate', () => {
  it('accepts a normal HTTP monitor', () => {
    expect(validate(form())).toEqual({})
  })

  it('needs a name and a target', () => {
    const errors = validate(form({ name: '  ', target: '' }))
    expect(errors.name).toBe('Enter a name')
    expect(errors.target).toBe('Enter a target')
  })

  it('keeps to the backend length limits', () => {
    expect(validate(form({ name: 'x'.repeat(101) })).name).toBe('Use at most 100 characters')
    expect(validate(form({ name: 'x'.repeat(100) })).name).toBeUndefined()
    expect(validate(form({ target: 'https://e.com/' + 'x'.repeat(2048) })).target).toBe('Use at most 2048 characters')
  })

  it('checks HTTP targets are URLs', () => {
    expect(validate(form({ target: 'example.com' })).target).toBe('Enter a URL starting with http:// or https://')
    expect(validate(form({ target: 'http://example.com' })).target).toBeUndefined()
    expect(validate(form({ target: 'https://example.com/a b' })).target).toBe("Target can't contain spaces")
  })

  it('checks TCP targets are host:port with a valid port', () => {
    expect(validate(form({ type: 'TCP', target: 'db.example.com:5432' })).target).toBeUndefined()
    expect(validate(form({ type: 'TCP', target: '[::1]:5432' })).target).toBeUndefined()
    for (const target of ['db.example.com', 'db.example.com:0', 'db.example.com:65536', 'db:abc']) {
      expect(validate(form({ type: 'TCP', target })).target).toBe('Enter host:port, with a port from 1 to 65535')
    }
  })

  it('only checks for spaces on TLS and DNS targets', () => {
    expect(validate(form({ type: 'TLS', target: 'example.com:8443' })).target).toBeUndefined()
    expect(validate(form({ type: 'DNS', target: 'example.com' })).target).toBeUndefined()
    expect(validate(form({ type: 'DNS', target: 'exa mple.com' })).target).toBe("Target can't contain spaces")
  })

  it('keeps the interval between 30 seconds and 24 hours', () => {
    expect(validate(form({ intervalSeconds: 29 })).intervalSeconds).toBeDefined()
    expect(validate(form({ intervalSeconds: 86_401 })).intervalSeconds).toBeDefined()
    expect(validate(form({ intervalSeconds: 30 })).intervalSeconds).toBeUndefined()
    expect(validate(form({ intervalSeconds: 86_400 })).intervalSeconds).toBeUndefined()
  })

  it('needs a whole-number timeout from 100 to 60000', () => {
    for (const timeoutMs of ['99', '60001', '', '1.5', 'abc']) {
      expect(validate(form({ timeoutMs })).timeoutMs).toBe('Enter a whole number from 100 to 60000')
    }
    expect(validate(form({ timeoutMs: '100' })).timeoutMs).toBeUndefined()
  })

  it('allows an empty expected status, otherwise 100 to 599', () => {
    expect(validate(form({ expectedStatus: '' })).expectedStatus).toBeUndefined()
    expect(validate(form({ expectedStatus: '204' })).expectedStatus).toBeUndefined()
    expect(validate(form({ expectedStatus: '0' })).expectedStatus).toBeDefined()
    expect(validate(form({ expectedStatus: '600' })).expectedStatus).toBeDefined()
  })

  it('ignores a leftover expected status on non-HTTP types', () => {
    expect(validate(form({ type: 'TCP', target: 'db:5432', expectedStatus: 'junk' })).expectedStatus).toBeUndefined()
  })
})

describe('toInput', () => {
  it('sends the expected status as a number for HTTP', () => {
    expect(toInput(form({ expectedStatus: ' 204 ' })).expectedStatus).toBe(204)
  })

  it('leaves the expected status out when it is empty or the type is not HTTP', () => {
    expect('expectedStatus' in toInput(form({ expectedStatus: '' }))).toBe(false)
    expect('expectedStatus' in toInput(form({ type: 'TCP', target: 'db:5432', expectedStatus: '200' }))).toBe(false)
  })

  it('trims text and turns the timeout into a number', () => {
    expect(toInput(form({ name: '  API  ', target: ' https://example.com ', timeoutMs: '3000' }))).toEqual({
      name: 'API',
      type: 'HTTP',
      target: 'https://example.com',
      intervalSeconds: 60,
      timeoutMs: 3000,
      enabled: true,
      onStatusPage: false,
    })
  })
})

describe('intervals', () => {
  it('adds a custom interval to the choices instead of dropping it', () => {
    const options = intervalOptions(120)
    expect(options.map((o) => o.seconds)).toEqual([30, 60, 120, 300, 900, 1800, 3600])
    expect(options.find((o) => o.seconds === 120)?.label).toBe('2 min')
    expect(intervalOptions(90).find((o) => o.seconds === 90)?.label).toBe('90s')
  })

  it('reads values back from a saved monitor, keeping seconds', () => {
    const monitor: Monitor = {
      id: 7,
      name: 'Shop',
      type: 'HTTP',
      target: 'https://shop.example.com',
      intervalSeconds: 120,
      timeoutMs: 3000,
      expectedStatus: null,
      enabled: false,
      createdAt: '2026-11-28T10:00:00Z',
      updatedAt: '2026-11-28T10:00:00Z',
      onStatusPage: false,
      inMaintenance: false,
    }
    expect(valuesFrom(monitor)).toEqual({
      name: 'Shop',
      type: 'HTTP',
      target: 'https://shop.example.com',
      intervalSeconds: 120,
      timeoutMs: '3000',
      expectedStatus: '',
      enabled: false,
      onStatusPage: false,
    })
  })
})
