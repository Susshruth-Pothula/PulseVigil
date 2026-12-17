export type Contact = { email: string | null; linkedin: string | null }
export type PublicSettings = { publicRead: boolean; contact: Contact }

export const PRIVATE_SETTINGS: PublicSettings = { publicRead: false, contact: { email: null, linkedin: null } }

function text(value: unknown): string | null {
  return typeof value === 'string' && value.trim() !== '' ? value : null
}

export function readPublicSettings(body: unknown): PublicSettings {
  if (typeof body !== 'object' || body === null) return PRIVATE_SETTINGS
  const settings = body as Record<string, unknown>
  const contact =
    typeof settings.contact === 'object' && settings.contact !== null
      ? (settings.contact as Record<string, unknown>)
      : {}
  return {
    publicRead: settings.publicRead === true,
    contact: { email: text(contact.email), linkedin: text(contact.linkedin) },
  }
}

export async function fetchPublicSettings(signal?: AbortSignal): Promise<PublicSettings> {
  const response = await fetch('/api/public/settings', { headers: { Accept: 'application/json' }, signal })
  if (!response.ok) {
    throw new Error(`Settings request failed (${response.status})`)
  }
  return readPublicSettings(await response.json())
}
