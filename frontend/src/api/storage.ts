import { AxiosError } from 'axios'
import { http, unwrap } from '../utils/request'
import type { components } from '../types/api.gen'

export type UserStorageMeta = components['schemas']['UserStorageMetaView']
export type UserStorageEntry = Omit<components['schemas']['UserStorageView'], 'value'> & {
  value: unknown
}

export interface StorageWriteOutcome {
  conflict: boolean
  entry: UserStorageEntry | null
}

export const storageApi = {
  listMeta: async (): Promise<UserStorageMeta[]> =>
    unwrap<UserStorageMeta[]>(await http.get('/user-storage')),

  get: async (key: string): Promise<UserStorageEntry> =>
    unwrap<UserStorageEntry>(await http.get(`/user-storage/${encodeURIComponent(key)}`)),

  put: async (key: string, value: unknown, ifMatch: number): Promise<StorageWriteOutcome> => {
    try {
      const entry = unwrap<UserStorageEntry>(
        await http.put(
          `/user-storage/${encodeURIComponent(key)}`,
          { value },
          { headers: { 'If-Match': String(ifMatch) } },
        ),
      )
      return { conflict: false, entry }
    } catch (error) {
      if (error instanceof AxiosError && error.response?.status === 409) {
        const body = error.response.data as { data?: UserStorageEntry | null } | undefined
        return { conflict: true, entry: body?.data ?? null }
      }
      throw error
    }
  },

  remove: async (key: string, ifMatch?: number): Promise<StorageWriteOutcome> => {
    try {
      await http.delete(`/user-storage/${encodeURIComponent(key)}`, {
        headers: ifMatch !== undefined ? { 'If-Match': String(ifMatch) } : undefined,
      })
      return { conflict: false, entry: null }
    } catch (error) {
      if (error instanceof AxiosError && error.response?.status === 409) {
        const body = error.response.data as { data?: UserStorageEntry | null } | undefined
        return { conflict: true, entry: body?.data ?? null }
      }
      throw error
    }
  },
}
