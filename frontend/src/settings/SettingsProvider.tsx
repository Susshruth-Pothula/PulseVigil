import { useEffect, useState, type ReactNode } from 'react'
import { fetchPublicSettings, PRIVATE_SETTINGS, type PublicSettings } from '../api/publicSettings.ts'
import { SettingsContext, type SettingsState } from './context.ts'

export function SettingsProvider({ children }: { children: ReactNode }) {
  const [settings, setSettings] = useState<SettingsState>({ ...PRIVATE_SETTINGS, loading: true })

  useEffect(() => {
    const controller = new AbortController()
    const finish = (loaded: PublicSettings) => {
      if (!controller.signal.aborted) setSettings({ ...loaded, loading: false })
    }
    fetchPublicSettings(controller.signal).then(finish, () => finish(PRIVATE_SETTINGS))
    return () => controller.abort()
  }, [])

  return <SettingsContext.Provider value={settings}>{children}</SettingsContext.Provider>
}
