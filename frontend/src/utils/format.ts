/** 统一时间与数字格式化工具（与等宽 tabular-nums 配合）。 */
export function formatDateTime(iso?: string | null): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

export function formatRoleNameTemplate(
  template: string,
  role: { name?: string; roleId?: string; roleIndex?: number; serverName?: string },
): string {
  const tpl = template.trim() || '{name}-{index}-{id}'
  const name = role.name || `角色_${role.roleId ?? ''}`
  return tpl
    .replace(/\{name\}/g, name)
    .replace(/\{id\}/g, role.roleId ?? '')
    .replace(/\{index\}/g, String(role.roleIndex ?? 0))
    .replace(/\{server\}/g, role.serverName ?? '')
    .slice(0, 128)
}
