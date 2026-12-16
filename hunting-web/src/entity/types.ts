export interface Choice {
  label: string
  value: string | number | boolean
}

export interface FieldDefinition {
  prop: string
  label: string
  type?: 'text' | 'textarea' | 'secret' | 'number' | 'select'
  required?: boolean
  min?: number
  hint?: string
  options?: Choice[]
  choicesFrom?: 'channels' | 'edgeNodes'
}

export interface ColumnDefinition {
  prop: string
  label: string
  minWidth?: number
}

export interface EntityDefinition {
  title: string
  singular: string
  description: string
  endpoint: string
  fields: FieldDefinition[]
  columns: ColumnDefinition[]
}
