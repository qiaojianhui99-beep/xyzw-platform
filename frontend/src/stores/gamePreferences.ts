import { create } from 'zustand'
import { persist } from 'zustand/middleware'
import { useAuthStore } from './authStore'

interface Preferences {
  nickname?: string
  notifyOnFinish?: boolean
  notes?: Record<string, string>
}
interface State {
  users: Record<string, Preferences>
  patch: (id: string, next: Preferences) => void
}

const defaults: Preferences = {}
const useGamePrefs = create<State>()(persist(set => ({
  users: {},
  patch: (id, next) => set(s => ({ users: { ...s.users, [id]: { ...s.users[id], ...next } } })),
}), { name: 'xyzw-local-display' }))

export function useGamePreferences() {
  const id = useAuthStore(s => s.currentUser?.userId)
  const value = useGamePrefs(s => id ? s.users[id] ?? defaults : defaults)
  const patch = useGamePrefs(s => s.patch)
  return { ...value, update: (next: Preferences) => { if (id) patch(id, next) } }
}
