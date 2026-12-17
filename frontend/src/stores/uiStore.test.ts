import { beforeEach, describe, expect, it } from 'vitest'
import { useUiStore } from './uiStore'

describe('uiStore', () => {
  beforeEach(() => {
    useUiStore.setState({ themeMode: 'light', sidebarCollapsed: false })
  })

  it('toggles theme mode cleanly between light and dark', () => {
    useUiStore.getState().toggleThemeMode()
    expect(useUiStore.getState().themeMode).toBe('dark')
    useUiStore.getState().toggleThemeMode()
    expect(useUiStore.getState().themeMode).toBe('light')
  })

  it('updates sidebar collapsed state', () => {
    useUiStore.getState().setSidebarCollapsed(true)
    expect(useUiStore.getState().sidebarCollapsed).toBe(true)
  })
})
