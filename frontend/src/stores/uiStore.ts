import { create } from 'zustand'

export type ThemeMode = 'light' | 'dark'

const THEME_STORAGE_KEY = 'theme'

function readInitialTheme(): ThemeMode {
  if (typeof window === 'undefined') return 'light'
  try {
    const saved = window.localStorage.getItem(THEME_STORAGE_KEY)
    if (saved === 'dark' || saved === 'light') return saved
  } catch {
    // 隐私模式或存储受限时回退浅色
  }
  return 'light'
}

export function applyThemeAttribute(mode: ThemeMode): void {
  if (typeof document === 'undefined') return
  document.documentElement.dataset.theme = mode
}

interface UiState {
  themeMode: ThemeMode
  sidebarCollapsed: boolean
  setThemeMode: (mode: ThemeMode) => void
  toggleThemeMode: () => void
  setSidebarCollapsed: (collapsed: boolean) => void
}

const initialTheme = readInitialTheme()
applyThemeAttribute(initialTheme)

export const useUiStore = create<UiState>((set, get) => ({
  themeMode: initialTheme,
  sidebarCollapsed: false,
  setThemeMode: (mode) => {
    applyThemeAttribute(mode)
    try {
      window.localStorage.setItem(THEME_STORAGE_KEY, mode)
    } catch {
      // ignore
    }
    set({ themeMode: mode })
  },
  toggleThemeMode: () => {
    const next: ThemeMode = get().themeMode === 'dark' ? 'light' : 'dark'
    get().setThemeMode(next)
  },
  setSidebarCollapsed: (sidebarCollapsed) => set({ sidebarCollapsed }),
}))
