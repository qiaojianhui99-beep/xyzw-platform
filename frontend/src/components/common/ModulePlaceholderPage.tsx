import { Card, Empty, Tag } from 'antd'

interface ModulePlaceholderPageProps {
  title: string
  stage: string
  description: string
}

/** 尚未落地的后续子模块占位卡片，保证侧边栏导航可正常访问且清晰标注阶段。 */
export function ModulePlaceholderPage({ title, stage, description }: ModulePlaceholderPageProps) {
  return (
    <Card className="console-card" title={title} extra={<Tag color="blue">{stage}</Tag>}>
      <Empty description={description} />
    </Card>
  )
}
