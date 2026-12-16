import { Card, Form, Input, Button, Tabs, App } from 'antd'
import { useNavigate } from 'react-router'
import { useEffect, useState } from 'react'
import { authApi, type LoginPayload, type RegisterPayload } from '../../api/auth'
import { apiErrorCode, broadcastAuth, ensureSession } from '../../utils/request'
import { useAuthStore } from '../../stores/authStore'

/**
 * 登录/注册页：接通后端契约与 setAuth/跳转；已登录或已恢复会话时回到控制台。
 */
export function LoginPage() {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const setAuth = useAuthStore((s) => s.setAuth)
  const authStatus = useAuthStore((s) => s.authStatus)
  const [tab, setTab] = useState<'login' | 'register'>('login')
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    if (authStatus === 'initializing') {
      void ensureSession()
    } else if (authStatus === 'authenticated') {
      navigate('/', { replace: true })
    }
  }, [authStatus, navigate])

  const onLogin = async (values: LoginPayload) => {
    setLoading(true)
    try {
      const result = await authApi.login(values)
      setAuth(result)
      broadcastAuth('token', result)
      navigate('/', { replace: true })
    } catch (e) {
      message.error(`登录失败：${apiErrorCode(e) ?? '未知错误'}`)
    } finally {
      setLoading(false)
    }
  }

  const onRegister = async (values: RegisterPayload) => {
    setLoading(true)
    try {
      await authApi.register(values)
      message.success('注册成功，请登录')
      setTab('login')
    } catch (e) {
      message.error(`注册失败：${apiErrorCode(e) ?? '未知错误'}`)
    } finally {
      setLoading(false)
    }
  }

  return (
    <div style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
      <Card title="xyzw-helper-v2" style={{ width: 380 }}>
        <Tabs
          activeKey={tab}
          onChange={(k) => setTab(k as 'login' | 'register')}
          items={[
            {
              key: 'login',
              label: '登录',
              children: (
                <Form<LoginPayload> layout="vertical" onFinish={onLogin}>
                  <Form.Item name="username" label="用户名" rules={[{ required: true, message: '请输入用户名' }]}>
                    <Input autoComplete="username" />
                  </Form.Item>
                  <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
                    <Input.Password autoComplete="current-password" />
                  </Form.Item>
                  <Button type="primary" htmlType="submit" block loading={loading}>
                    登录
                  </Button>
                </Form>
              ),
            },
            {
              key: 'register',
              label: '注册',
              children: (
                <Form<RegisterPayload> layout="vertical" onFinish={onRegister}>
                  <Form.Item name="username" label="用户名" rules={[{ required: true, message: '请输入用户名' }]}>
                    <Input autoComplete="username" />
                  </Form.Item>
                  <Form.Item name="displayName" label="显示名">
                    <Input />
                  </Form.Item>
                  <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
                    <Input.Password autoComplete="new-password" />
                  </Form.Item>
                  <Button type="primary" htmlType="submit" block loading={loading}>
                    注册
                  </Button>
                </Form>
              ),
            },
          ]}
        />
      </Card>
    </div>
  )
}
