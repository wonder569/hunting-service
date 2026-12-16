export type PageQuery = Record<string, unknown>

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  pageSize: number
}

/**
 * 页面统一使用 pageIndex 作为前端分页字段，服务端统一接收 page。
 */
export function toPageParams(params: PageQuery = {}) {
  const { pageIndex, page, ...rest } = params
  const requestedPage = Number(page ?? pageIndex ?? 1)
  const safePage = Number.isFinite(requestedPage) && requestedPage > 0
    ? Math.floor(requestedPage)
    : 1
  return { ...rest, page: safePage }
}

export function getApiErrorMessage(error: unknown, fallback = '操作失败'): string {
  if (error instanceof Error && error.message) {
    return error.message
  }
  return fallback
}
