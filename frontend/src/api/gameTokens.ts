import { http, unwrap } from '../utils/request'
import type { components } from '../types/api.gen'

export type TokenSummary = components['schemas']['TokenSummaryView']
export type TokenReveal = components['schemas']['TokenRevealView']
export type TokenUpdatePayload = components['schemas']['TokenUpdateRequest']
export type TokenGroup = components['schemas']['TokenGroupView']
export type GameRole = components['schemas']['GameRoleView']
export type GameRolePayload = components['schemas']['GameRoleRequest']
export type WechatQrSession = components['schemas']['WechatQrSessionView']
export type WechatQrRole = components['schemas']['WechatQrRoleView']
export type WechatQrSelection = components['schemas']['Selection']
export type WechatQrConfirmPayload = components['schemas']['WechatQrConfirmRequest']

/**
 * Token 保险箱 + 微信扫码（方案 A 唯一获取入口）+ 分组 + 角色 API。
 * 注意：reveal 永不进入 Query 缓存，仅按需直调并由组件局部内存短期持有。
 */
export const gameTokensApi = {
  list: async (): Promise<TokenSummary[]> =>
    unwrap<TokenSummary[]>(await http.get('/game-tokens')),

  update: async (id: string, payload: TokenUpdatePayload): Promise<TokenSummary> =>
    unwrap<TokenSummary>(await http.put(`/game-tokens/${encodeURIComponent(id)}`, payload)),

  remove: async (id: string): Promise<void> => {
    await http.delete(`/game-tokens/${encodeURIComponent(id)}`)
  },

  reveal: async (id: string): Promise<TokenReveal> =>
    unwrap<TokenReveal>(await http.post(`/game-tokens/${encodeURIComponent(id)}/reveal`)),

  // 微信扫码（方案 A 唯一获取入口）
  // poll 在扫码确认后需同步调用 Hortor 登录与角色列表拉取，confirm 需逐角色换取凭据，单独放宽超时
  createWechatQrSession: async (): Promise<WechatQrSession> =>
    unwrap<WechatQrSession>(
      await http.post('/game-tokens/wechat-qr/sessions', undefined, { timeout: 30_000 }),
    ),

  pollWechatQrSession: async (sessionId: string, signal?: AbortSignal): Promise<WechatQrSession> =>
    unwrap<WechatQrSession>(
      await http.get(`/game-tokens/wechat-qr/sessions/${encodeURIComponent(sessionId)}`, {
        timeout: 60_000,
        signal,
      }),
    ),

  confirmWechatQrSession: async (
    sessionId: string,
    payload: WechatQrConfirmPayload,
  ): Promise<TokenSummary[]> =>
    unwrap<TokenSummary[]>(
      await http.post(
        `/game-tokens/wechat-qr/sessions/${encodeURIComponent(sessionId)}/confirm`,
        payload,
        { timeout: 60_000 },
      ),
    ),

  cancelWechatQrSession: async (sessionId: string): Promise<void> => {
    await http.delete(`/game-tokens/wechat-qr/sessions/${encodeURIComponent(sessionId)}`)
  },

  // 分组管理
  listGroups: async (): Promise<TokenGroup[]> =>
    unwrap<TokenGroup[]>(await http.get('/game-tokens/groups')),

  createGroup: async (name: string): Promise<TokenGroup> =>
    unwrap<TokenGroup>(await http.post('/game-tokens/groups', { name })),

  deleteGroup: async (groupId: string): Promise<void> => {
    await http.delete(`/game-tokens/groups/${encodeURIComponent(groupId)}`)
  },

  addGroupMember: async (groupId: string, tokenId: string): Promise<void> => {
    await http.post(`/game-tokens/groups/${encodeURIComponent(groupId)}/members`, { tokenId })
  },

  removeGroupMember: async (groupId: string, tokenId: string): Promise<void> => {
    await http.delete(
      `/game-tokens/groups/${encodeURIComponent(groupId)}/members/${encodeURIComponent(tokenId)}`,
    )
  },

  // 角色管理
  listRoles: async (tokenId: string): Promise<GameRole[]> =>
    unwrap<GameRole[]>(await http.get(`/game-tokens/${encodeURIComponent(tokenId)}/roles`)),

  createRole: async (tokenId: string, payload: GameRolePayload): Promise<GameRole> =>
    unwrap<GameRole>(
      await http.post(`/game-tokens/${encodeURIComponent(tokenId)}/roles`, payload),
    ),

  updateRole: async (
    tokenId: string,
    roleId: string,
    payload: GameRolePayload,
  ): Promise<GameRole> =>
    unwrap<GameRole>(
      await http.put(
        `/game-tokens/${encodeURIComponent(tokenId)}/roles/${encodeURIComponent(roleId)}`,
        payload,
      ),
    ),

  deleteRole: async (tokenId: string, roleId: string): Promise<void> => {
    await http.delete(
      `/game-tokens/${encodeURIComponent(tokenId)}/roles/${encodeURIComponent(roleId)}`,
    )
  },
}
