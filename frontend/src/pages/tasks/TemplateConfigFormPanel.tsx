import { DeleteOutlined, PlusOutlined } from '@ant-design/icons'
import { Alert, Button, Col, Input, InputNumber, Row, Select, Space, Switch, Tag, Typography } from 'antd'
import { useMemo, useState } from 'react'
import {
  BLACK_MARKET_ITEM_CATALOG,
  normalizeRedeemCodesInput,
  readPurchaseListField,
  readStringArrayField,
  type PurchaseItemEntry,
  type TemplateFieldDef,
  type TemplateFormSchema,
} from '../../utils/templateConfigForm'

const { Text } = Typography

interface TemplateConfigFormPanelProps {
  schema: TemplateFormSchema
  config: Record<string, unknown>
  onChangeField: (key: string, value: unknown) => void
}

function StringArrayFieldEditor({
  field,
  config,
  onChangeField,
}: {
  field: Extract<TemplateFieldDef, { type: 'stringArray' }>
  config: Record<string, unknown>
  onChangeField: (key: string, value: unknown) => void
}) {
  const currentCodes = useMemo(
    () => readStringArrayField(config, field.key, field.defaultValue),
    [config, field.key, field.defaultValue],
  )
  const canonicalText = currentCodes.join('\n')
  const [localDraft, setLocalDraft] = useState<{ canonical: string; text: string } | null>(null)
  const draft = localDraft && localDraft.canonical === canonicalText ? localDraft.text : canonicalText

  return (
    <Space orientation="vertical" size={6} style={{ width: '100%' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <Text strong style={{ fontSize: 13 }}>
          {field.label}
        </Text>
        <Tag color={currentCodes.length > 0 ? 'blue' : 'default'} style={{ marginInlineEnd: 0 }}>
          已识别 {currentCodes.length} 个
        </Tag>
      </div>
      <Input.TextArea
        aria-label={field.label}
        value={draft}
        onChange={(e) => {
          const nextDraft = e.target.value
          const normalized = normalizeRedeemCodesInput(nextDraft)
          setLocalDraft({ canonical: normalized.join('\n'), text: nextDraft })
          onChangeField(field.key, normalized)
        }}
        rows={4}
        placeholder={field.placeholder}
        spellCheck={false}
        style={{ fontFamily: 'var(--font-mono)', fontSize: 13 }}
      />
      {field.description && (
        <Text type="secondary" style={{ fontSize: 12 }}>
          {field.description}
        </Text>
      )}
    </Space>
  )
}

function PurchaseListFieldEditor({
  field,
  config,
  onChangeField,
}: {
  field: Extract<TemplateFieldDef, { type: 'purchaseList' }>
  config: Record<string, unknown>
  onChangeField: (key: string, value: unknown) => void
}) {
  const items = useMemo(
    () => readPurchaseListField(config, field.key, field.defaultValue),
    [config, field.key, field.defaultValue],
  )

  const updateItem = (index: number, patch: Partial<PurchaseItemEntry>) => {
    const next = items.map((item, idx) => (idx === index ? { ...item, ...patch } : item))
    onChangeField(field.key, next)
  }

  const removeItem = (index: number) => {
    onChangeField(
      field.key,
      items.filter((_, idx) => idx !== index),
    )
  }

  const addItem = () => {
    const existingIds = new Set(items.map((item) => item.itemId))
    const nextCatalog = BLACK_MARKET_ITEM_CATALOG.find((opt) => !existingIds.has(opt.value))
    const nextId = nextCatalog ? nextCatalog.value : 2001
    const nextDiscount = nextId === 1012 ? 7 : 10
    onChangeField(field.key, [...items, { itemId: nextId, discount: nextDiscount }])
  }

  return (
    <Space orientation="vertical" size={8} style={{ width: '100%' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <Text strong style={{ fontSize: 13 }}>
          {field.label}
        </Text>
        <Button size="small" icon={<PlusOutlined />} onClick={addItem}>
          添加商品
        </Button>
      </div>
      {items.length === 0 ? (
        <Alert
          type="warning"
          showIcon
          title="采购清单不能为空，请至少添加 1 项商品配置"
        />
      ) : (
        <Space orientation="vertical" size={6} style={{ width: '100%' }}>
          {items.map((item, index) => {
            const matchedOption = BLACK_MARKET_ITEM_CATALOG.find((opt) => opt.value === item.itemId)
            return (
              <div
                key={`${index}-${item.itemId}`}
                style={{
                  display: 'flex',
                  flexWrap: 'wrap',
                  alignItems: 'center',
                  gap: 8,
                  padding: '6px 8px',
                  borderRadius: 6,
                  border: '1px solid var(--color-border)',
                  background: 'var(--color-surface-muted)',
                }}
              >
                <Select<number>
                  size="small"
                  style={{ width: 170 }}
                  placeholder="快捷选常用商品"
                  value={matchedOption ? item.itemId : undefined}
                  options={BLACK_MARKET_ITEM_CATALOG.map((opt) => ({
                    label: opt.label,
                    value: opt.value,
                  }))}
                  onChange={(val) => updateItem(index, { itemId: val })}
                />
                <Space size={4}>
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    itemId
                  </Text>
                  <InputNumber
                    size="small"
                    aria-label={`商品 ${index + 1} ID`}
                    min={1}
                    max={999999}
                    precision={0}
                    style={{ width: 92 }}
                    value={item.itemId}
                    onChange={(val) => {
                      if (typeof val === 'number' && Number.isFinite(val)) {
                        updateItem(index, { itemId: Math.trunc(val) })
                      }
                    }}
                  />
                </Space>
                <Space size={4}>
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    折扣(1-10)
                  </Text>
                  <InputNumber
                    size="small"
                    aria-label={`商品 ${index + 1} 折扣`}
                    min={1}
                    max={10}
                    precision={0}
                    style={{ width: 72 }}
                    value={item.discount}
                    onChange={(val) => {
                      if (typeof val === 'number' && Number.isFinite(val)) {
                        updateItem(index, { discount: Math.trunc(val) })
                      }
                    }}
                  />
                </Space>
                <Button
                  size="small"
                  type="text"
                  danger
                  aria-label={`移除商品 ${index + 1}`}
                  icon={<DeleteOutlined />}
                  onClick={() => removeItem(index)}
                />
              </div>
            )
          })}
        </Space>
      )}
      {field.description && (
        <Text type="secondary" style={{ fontSize: 12 }}>
          {field.description}
        </Text>
      )}
    </Space>
  )
}

export function TemplateConfigFormPanel({
  schema,
  config,
  onChangeField,
}: TemplateConfigFormPanelProps) {
  const groups = useMemo(() => {
    const map = new Map<string, TemplateFieldDef[]>()
    for (const field of schema.fields) {
      const groupName = field.group ?? '基本参数'
      const list = map.get(groupName) ?? []
      list.push(field)
      map.set(groupName, list)
    }
    return Array.from(map.entries())
  }, [schema.fields])

  if (schema.fields.length === 0) {
    return (
      <Alert
        type="info"
        showIcon
        title={`${schema.title}无需额外配置参数`}
        description="可直接保存使用默认配置；如需附加自定义字段，可切换至“高级 JSON”。"
      />
    )
  }

  return (
    <Space
      orientation="vertical"
      size={12}
      style={{ width: '100%' }}
      data-testid="template-config-form"
    >
      {groups.map(([groupName, fields]) => (
        <div
          key={groupName}
          style={{
            padding: '10px 12px',
            borderRadius: 8,
            border: '1px solid var(--color-border)',
            background: 'var(--color-surface-muted)',
          }}
        >
          {groups.length > 1 && (
            <div style={{ marginBottom: 8 }}>
              <Text strong style={{ fontSize: 13 }}>
                {groupName}
              </Text>
            </div>
          )}
          <Row gutter={[12, 10]}>
            {fields.map((field) => {
              if (field.type === 'stringArray') {
                return (
                  <Col key={field.key} span={24}>
                    <StringArrayFieldEditor
                      field={field}
                      config={config}
                      onChangeField={onChangeField}
                    />
                  </Col>
                )
              }
              if (field.type === 'purchaseList') {
                return (
                  <Col key={field.key} span={24}>
                    <PurchaseListFieldEditor
                      field={field}
                      config={config}
                      onChangeField={onChangeField}
                    />
                  </Col>
                )
              }
              if (field.type === 'boolean') {
                const checked =
                  typeof config[field.key] === 'boolean'
                    ? (config[field.key] as boolean)
                    : field.defaultValue
                return (
                  <Col key={field.key} xs={24} sm={12}>
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        gap: 8,
                        padding: '4px 6px',
                      }}
                    >
                      <div style={{ minWidth: 0 }}>
                        <Text style={{ fontSize: 13 }}>{field.label}</Text>
                        {field.description && (
                          <div>
                            <Text type="secondary" style={{ fontSize: 11 }}>
                              {field.description}
                            </Text>
                          </div>
                        )}
                      </div>
                      <Switch
                        size="small"
                        aria-label={field.label}
                        checked={checked}
                        onChange={(val) => onChangeField(field.key, val)}
                      />
                    </div>
                  </Col>
                )
              }
              if (field.type === 'number') {
                const value =
                  typeof config[field.key] === 'number'
                    ? (config[field.key] as number)
                    : field.defaultValue
                return (
                  <Col key={field.key} xs={24} sm={12}>
                    <Space orientation="vertical" size={4} style={{ width: '100%' }}>
                      <Text style={{ fontSize: 12 }}>{field.label}</Text>
                      <InputNumber
                        size="small"
                        aria-label={field.label}
                        min={field.min}
                        max={field.max}
                        step={field.step ?? 1}
                        precision={0}
                        value={value < field.min ? null : value}
                        placeholder={field.defaultValue < field.min ? '必填' : undefined}
                        style={{ width: '100%' }}
                        onChange={(val) => {
                          if (val === null && field.defaultValue < field.min) onChangeField(field.key, field.defaultValue)
                          if (typeof val === 'number' && Number.isFinite(val)) {
                            onChangeField(field.key, Math.trunc(val))
                          }
                        }}
                      />
                      {field.description && (
                        <Text type="secondary" style={{ fontSize: 11 }}>
                          {field.description}
                        </Text>
                      )}
                    </Space>
                  </Col>
                )
              }
              const selectValue =
                config[field.key] !== undefined ? config[field.key] : field.defaultValue
              return (
                <Col key={field.key} xs={24} sm={12}>
                  <Space orientation="vertical" size={4} style={{ width: '100%' }}>
                    <Text style={{ fontSize: 12 }}>{field.label}</Text>
                    <Select
                      size="small"
                      aria-label={field.label}
                      value={selectValue as string | number}
                      style={{ width: '100%' }}
                      options={field.options.map((opt) => ({
                        label: opt.label,
                        value: opt.value,
                      }))}
                      onChange={(val) => onChangeField(field.key, val)}
                    />
                    {field.description && (
                      <Text type="secondary" style={{ fontSize: 11 }}>
                        {field.description}
                      </Text>
                    )}
                  </Space>
                </Col>
              )
            })}
          </Row>
        </div>
      ))}
    </Space>
  )
}
