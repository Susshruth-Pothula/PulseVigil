import { createContext, useContext } from 'react'
import { PRIVATE_SETTINGS, type PublicSettings } from '../api/publicSettings.ts'

export type SettingsState = PublicSettings & { loading: boolean }

export const SettingsContext = createContext<SettingsState>({ ...PRIVATE_SETTINGS, loading: false })

export function useSettings(): SettingsState {
  return useContext(SettingsContext)
}
