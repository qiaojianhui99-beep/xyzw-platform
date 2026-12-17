import {
  AuditOutlined,
  CalendarOutlined,
  DashboardOutlined,
  FileTextOutlined,
  HistoryOutlined,
  KeyOutlined,
  LockOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  MoonOutlined,
  SafetyOutlined,
  SettingOutlined,
  SunOutlined,
  TeamOutlined,
  UserOutlined,
} from '@ant-design/icons'
import { Button, Dropdown, Layout, Menu, Space, Tag, Tooltip, type MenuProps } from 'antd'
import { useMemo, useState } from 'react'
import { Outlet, useLocation, useNavigate } from 'react-router'
import { authApi } from '../../api/auth'
import { queryClient } from '../../app/queryClient'
import { useAuthStore } from '../../stores/authStore'
import { useUiStore } from '../../stores/uiStore'
import { broadcastAuth } from '../../utils/request'
import { ChangePasswordModal } from './ChangePasswordModal'

const { Header, Sider, Content } = Layout

const PAGE_TITLES: Array<{ match: (path: string) => boolean; title: string }> = [
  { match: (p) => p === '/', title: '控制台概览' },
  { match: (p) => p.startsWith('/tokens'), title: 'Token 保险箱' },
  { match: (p) => p.startsWith('/tasks/templates'), title: '任务模板' },
  { match: (p) => p.startsWith('/tasks/schedules'), title: '定时计划' },
  { match: (p) => p.startsWith('/tasks/runs'), title: '执行记录' },
  { match: (p) => p.startsWith('/settings'), title: '个人与云同步' },
  { match: (p) => p.startsWith('/admin/audit-logs'), title: '审计日志' },
  { match: (p) => p.startsWith('/admin/users'), title: '会话管控' },
]

export function AppLayout() {
  const navigate = useNavigate()
  const location = useLocation()
  const currentUser = useAuthStore((s) => s.currentUser)
  const clearAuth = useAuthStore((s) => s.clearAuth)
  const themeMode = useUiStore((s) => s.themeMode)
  const toggleThemeMode = useUiStore((s) => s.toggleThemeMode)
  const collapsed = useUiStore((s) => s.sidebarCollapsed)
  const setCollapsed = useUiStore((s) => s.setSidebarCollapsed)
  const [passwordModalOpen, setPasswordModalOpen] = useState(false)

  const isAdmin = currentUser?.roles.includes('ROLE_ADMIN') ?? false

  const selectedKey = useMemo(() => {
    const p = location.pathname
    if (p.startsWith('/tokens')) return '/tokens'
    if (p.startsWith('/tasks/templates')) return '/tasks/templates'
    if (p.startsWith('/tasks/schedules')) return '/tasks/schedules'
    if (p.startsWith('/tasks/runs')) return '/tasks/runs'
    if (p.startsWith('/settings')) return '/settings'
    if (p.startsWith('/admin/audit-logs')) return '/admin/audit-logs'
    if (p.startsWith('/admin/users')) return '/admin/users'
    return '/'
  }, [location.pathname])

  const pageTitle = useMemo(() => {
    const found = PAGE_TITLES.find((item) => item.match(location.pathname))
    return found?.title ?? 'xyzw-helper-v2'
  }, [location.pathname])

  const menuItems = useMemo<MenuProps['items']>(() => {
    const base: NonNullable<MenuProps['items']> = [
      { key: '/', icon: <DashboardOutlined />, label: '控制台概览' },
      { key: '/tokens', icon: <KeyOutlined />, label: 'Token 保险箱' },
      {
        type: 'group',
        label: collapsed ? undefined : '任务编排',
        children: [
          { key: '/tasks/templates', icon: <FileTextOutlined />, label: '任务模板' },
          { key: '/tasks/schedules', icon: <CalendarOutlined />, label: '定时计划' },
          { key: '/tasks/runs', icon: <HistoryOutlined />, label: '执行记录' },
        ],
      },
      { key: '/settings', icon: <SettingOutlined />, label: '个人与云同步' },
    ]
    if (isAdmin) {
      base.push({
        type: 'group',
        label: collapsed ? undefined : '系统管理',
        children: [
          { key: '/admin/audit-logs', icon: <AuditOutlined />, label: '审计日志' },
          { key: '/admin/users', icon: <TeamOutlined />, label: '会话管控' },
        ],
      })
    }
    return base
  }, [collapsed, isAdmin])

  const handleLogout = async () => {
    try {
      await authApi.logout()
    } finally {
      broadcastAuth('logout')
      clearAuth()
      queryClient.clear()
      navigate('/login', { replace: true })
    }
  }

  const userMenuItems: MenuProps['items'] = [
    {
      key: 'password',
      icon: <LockOutlined />,
      label: '修改密码',
      onClick: () => setPasswordModalOpen(true),
    },
    { type: 'divider' },
    {
      key: 'logout',
      icon: <LogoutOutlined />,
      label: '退出登录',
      danger: true,
      onClick: () => void handleLogout(),
    },
  ]

  return (
    <Layout style={{ minHeight: '100vh', background: 'var(--color-bg)' }}>
      <Sider
        collapsible
        collapsed={collapsed}
        onCollapse={setCollapsed}
        trigger={null}
        width={224}
        breakpoint="lg"
        style={{
          background: 'var(--color-surface)',
          borderRight: '1px solid var(--color-border)',
          position: 'sticky',
          top: 0,
          height: '100vh',
          overflow: 'auto',
        }}
      >
        <div
          style={{
            height: 56,
            display: 'flex',
            alignItems: 'center',
            gap: 10,
            padding: collapsed ? '0 22px' : '0 18px',
            borderBottom: '1px solid var(--color-border)',
            color: 'var(--color-text-primary)',
            fontWeight: 700,
            fontSize: 15,
            whiteSpace: 'nowrap',
            overflow: 'hidden',
          }}
        >
          <SafetyOutlined style={{ fontSize: 19, color: 'var(--color-accent)', flexShrink: 0 }} />
          {!collapsed && <span>XYZW Console</span>}
        </div>
        <Menu
          mode="inline"
          selectedKeys={[selectedKey]}
          items={menuItems}
          onClick={({ key }) => navigate(key)}
          style={{ borderInlineEnd: 'none', paddingTop: 8, background: 'transparent' }}
        />
      </Sider>

      <Layout style={{ background: 'var(--color-bg)' }}>
        <Header
          style={{
            height: 56,
            lineHeight: '56px',
            padding: '0 20px',
            background: 'var(--color-surface)',
            borderBottom: '1px solid var(--color-border)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            position: 'sticky',
            top: 0,
            zIndex: 100,
          }}
        >
          <Space size={12}>
            <Tooltip title={collapsed ? '展开侧边栏' : '收起侧边栏'}>
              <Button
                type="text"
                aria-label={collapsed ? '展开侧边栏' : '收起侧边栏'}
                icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
                onClick={() => setCollapsed(!collapsed)}
              />
            </Tooltip>
            <span style={{ fontSize: 16, fontWeight: 600, color: 'var(--color-text-primary)' }}>
              {pageTitle}
            </span>
          </Space>

          <Space size={10}>
            <Tooltip title={themeMode === 'dark' ? '切换浅色主题' : '切换深色主题'}>
              <Button
                type="text"
                aria-label={themeMode === 'dark' ? '切换浅色主题' : '切换深色主题'}
                icon={themeMode === 'dark' ? <SunOutlined /> : <MoonOutlined />}
                onClick={toggleThemeMode}
              />
            </Tooltip>

            <Dropdown menu={{ items: userMenuItems }} placement="bottomRight" trigger={['click']}>
              <Button type="text" style={{ height: 36, paddingInline: 10 }}>
                <Space size={8}>
                  <UserOutlined />
                  <span>{currentUser?.displayName || currentUser?.username || '用户'}</span>
                  {isAdmin && <Tag color="blue" style={{ marginInlineEnd: 0 }}>ADMIN</Tag>}
                </Space>
              </Button>
            </Dropdown>
          </Space>
        </Header>

        <Content style={{ padding: 24, maxWidth: 1440, width: '100%', margin: '0 auto' }}>
          <Outlet />
        </Content>
      </Layout>

      <ChangePasswordModal open={passwordModalOpen} onClose={() => setPasswordModalOpen(false)} />
    </Layout>
  )
}
