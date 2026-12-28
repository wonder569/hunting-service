export type FormItemType = 'input' | 'select' | 'date' | 'textarea' | 'number' | 'password'

export interface FormOption {
  label: string
  value: string | number | boolean
}

export interface FormItem {
  prop: string
  label: string
  type: FormItemType
  options?: FormOption[]
  required?: boolean
  min?: number
  
  placeholder?: string
  rows?: number
  col?: number
  row?: boolean
  wide?: boolean
  disabled?: boolean
}

export interface TableButton {
  label: string
  type?: 'primary' | 'danger' | 'warning' | 'info' | 'success'
  click: (row: any, index: number) => void
}

export interface TableColumn {
  prop: string
  label: string
  width?: number | string
  minWidth?: number | string
  btns?: TableButton[]
  fixed?: 'left' | 'right'
}

export interface PageData {
  total: number
  pageIndex: number
  pageSize: number
}
