import {
  CheckCircleOutlined,
  ClockCircleOutlined,
  CloseCircleOutlined,
  ExclamationCircleOutlined,
  MinusCircleOutlined,
  PauseCircleOutlined,
  PlayCircleOutlined,
  StopOutlined,
  SyncOutlined,
} from '@ant-design/icons'
import { Tag } from 'antd'

interface StatusTagProps {
  status?: string | null
}

/** Run / Step 状态标签：颜色 + 图标 + 文本三维表达。 */
export function RunStatusTag({ status }: StatusTagProps) {
  switch (status) {
    case 'PENDING':
      return (
        <Tag icon={<ClockCircleOutlined />} color="default">
          排队中
        </Tag>
      )
    case 'RUNNING':
      return (
        <Tag icon={<SyncOutlined spin />} color="processing">
          运行中
        </Tag>
      )
    case 'SUCCEEDED':
      return (
        <Tag icon={<CheckCircleOutlined />} color="success">
          成功
        </Tag>
      )
    case 'FAILED':
      return (
        <Tag icon={<CloseCircleOutlined />} color="error">
          失败
        </Tag>
      )
    case 'CANCELED':
    case 'CANCELLED':
      return (
        <Tag icon={<StopOutlined />} color="default">
          已取消
        </Tag>
      )
    case 'TIMEOUT':
      return (
        <Tag icon={<ExclamationCircleOutlined />} color="warning">
          超时
        </Tag>
      )
    case 'SKIPPED':
      return (
        <Tag icon={<MinusCircleOutlined />} color="default">
          已跳过
        </Tag>
      )
    default:
      return <Tag color="default">{status || '未知'}</Tag>
  }
}

/** 计划任务状态标签：ENABLED / PAUSED。 */
export function ScheduleStatusTag({ status }: StatusTagProps) {
  if (status === 'ENABLED') {
    return (
      <Tag icon={<PlayCircleOutlined />} color="success">
        启用中
      </Tag>
    )
  }
  if (status === 'PAUSED') {
    return (
      <Tag icon={<PauseCircleOutlined />} color="warning">
        已暂停
      </Tag>
    )
  }
  return <Tag color="default">{status || '未知'}</Tag>
}
