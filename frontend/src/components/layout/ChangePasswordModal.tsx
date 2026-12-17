import { App, Form, Input, Modal } from 'antd'
import { useState } from 'react'
import { authApi } from '../../api/auth'
import { useAuthStore } from '../../stores/authStore'
import { apiErrorMessage, broadcastAuth } from '../../utils/request'

interface ChangePasswordModalProps {
  open: boolean
  onClose: () => void
}

interface PasswordFormValues {
  oldPassword: string
  newPassword: string
  confirmPassword: string
}

export function ChangePasswordModal({ open, onClose }: ChangePasswordModalProps) {
  const { message } = App.useApp()
  const [form] = Form.useForm<PasswordFormValues>()
  const setAuth = useAuthStore((s) => s.setAuth)
  const [submitting, setSubmitting] = useState(false)

  const handleOk = async () => {
    const values = await form.validateFields()
    setSubmitting(true)
    try {
      const payload = await authApi.changePassword({
        oldPassword: values.oldPassword,
        newPassword: values.newPassword,
      })
      setAuth(payload)
      broadcastAuth('token', payload)
      message.success('密码修改成功，其他终端已自动下线')
      form.resetFields()
      onClose()
    } catch (error) {
      message.error(apiErrorMessage(error, '密码修改失败'))
    } finally {
      setSubmitting(false)
    }
  }

  const handleCancel = () => {
    form.resetFields()
    onClose()
  }

  return (
    <Modal
      title="修改登录密码"
      open={open}
      onOk={() => void handleOk()}
      onCancel={handleCancel}
      confirmLoading={submitting}
      okText="确认修改"
      cancelText="取消"
      width={440}
      destroyOnHidden
    >
      <Form<PasswordFormValues> form={form} layout="vertical" requiredMark="optional">
        <Form.Item
          name="oldPassword"
          label="当前密码"
          rules={[{ required: true, message: '请输入当前密码' }]}
        >
          <Input.Password autoComplete="current-password" placeholder="输入当前登录密码" />
        </Form.Item>
        <Form.Item
          name="newPassword"
          label="新密码"
          extra="8～64 位，须同时包含字母与数字"
          rules={[
            { required: true, message: '请输入新密码' },
            { min: 8, max: 64, message: '密码长度须为 8～64 位' },
            {
              pattern: /^(?=.*[A-Za-z])(?=.*\d).+$/,
              message: '密码须同时包含字母与数字',
            },
          ]}
        >
          <Input.Password autoComplete="new-password" placeholder="输入新密码" />
        </Form.Item>
        <Form.Item
          name="confirmPassword"
          label="确认新密码"
          dependencies={['newPassword']}
          rules={[
            { required: true, message: '请再次输入新密码' },
            ({ getFieldValue }) => ({
              validator(_, value) {
                if (!value || getFieldValue('newPassword') === value) {
                  return Promise.resolve()
                }
                return Promise.reject(new Error('两次输入的新密码不一致'))
              },
            }),
          ]}
        >
          <Input.Password autoComplete="new-password" placeholder="再次输入新密码" />
        </Form.Item>
      </Form>
    </Modal>
  )
}
