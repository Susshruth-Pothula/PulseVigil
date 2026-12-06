import { describe, expect, it } from 'vitest'
import { parseLiveMessage } from './events.ts'

describe('live messages', () => {
  it('reads the messages the backend sends', () => {
    expect(parseLiveMessage('{"type":"ready"}')).toEqual({ type: 'ready' })
    expect(
      parseLiveMessage(
        '{"type":"check.result","monitorId":7,"region":"eu-central","status":"DOWN","responseTimeMs":120,"checkedAt":"2026-12-06T12:00:00Z"}',
      ),
    ).toEqual({ type: 'check.result', monitorId: 7 })
    expect(parseLiveMessage('{"type":"incident.changed","incidentId":3,"monitorId":7,"change":"REOPENED"}')).toEqual({
      type: 'incident.changed',
      incidentId: 3,
      monitorId: 7,
      change: 'REOPENED',
    })
    expect(parseLiveMessage('{"type":"monitor.changed","monitorId":7,"change":"DELETED"}')).toEqual({
      type: 'monitor.changed',
      monitorId: 7,
      change: 'DELETED',
    })
  })

  it('ignores anything else', () => {
    for (const data of [
      'not json',
      'null',
      '42',
      '[]',
      '{}',
      '{"type":"subscribe"}',
      '{"type":"check.result"}',
      '{"type":"check.result","monitorId":"7"}',
      '{"type":"check.result","monitorId":0}',
      '{"type":"check.result","monitorId":1.5}',
      '{"type":"monitor.changed","monitorId":7,"change":"RENAMED"}',
      '{"type":"incident.changed","incidentId":3,"monitorId":7}',
      '{"type":"incident.changed","monitorId":7,"change":"OPENED"}',
    ]) {
      expect(parseLiveMessage(data), data).toBeNull()
    }
    expect(parseLiveMessage(new ArrayBuffer(4))).toBeNull()
  })
})
