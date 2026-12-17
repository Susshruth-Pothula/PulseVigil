import { describe, expect, it } from 'vitest'
import { PRIVATE_SETTINGS, readPublicSettings } from './publicSettings.ts'

describe('reading public settings', () => {
  it('reads public read and the contact details', () => {
    expect(
      readPublicSettings({
        publicRead: true,
        contact: { email: 'contact@example.com', linkedin: 'https://www.linkedin.com/in/example' },
      }),
    ).toEqual({
      publicRead: true,
      contact: { email: 'contact@example.com', linkedin: 'https://www.linkedin.com/in/example' },
    })
  })

  it('only opens up for a real true', () => {
    expect(readPublicSettings({ publicRead: 'true' }).publicRead).toBe(false)
    expect(readPublicSettings({ publicRead: 1 }).publicRead).toBe(false)
    expect(readPublicSettings({}).publicRead).toBe(false)
  })

  it('treats missing, blank or odd contact values as not set', () => {
    expect(readPublicSettings({ publicRead: true, contact: { email: '  ', linkedin: 42 } }).contact).toEqual({
      email: null,
      linkedin: null,
    })
    expect(readPublicSettings({ publicRead: true, contact: null }).contact).toEqual({ email: null, linkedin: null })
  })

  it('falls back to private for anything that is not an object', () => {
    expect(readPublicSettings(null)).toEqual(PRIVATE_SETTINGS)
    expect(readPublicSettings('publicRead')).toEqual(PRIVATE_SETTINGS)
  })
})
