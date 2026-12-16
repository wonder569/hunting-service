<template>
  <div >
    <slot name="tools" />
    <el-table
      v-loading="loading"
      style="width: 100%; margin: 10px 0"
      border
      :data="tableData"
      stripe
    >
      <template v-for="item in tableColumns" :key="item.prop">
        <el-table-column
          v-if="item.btns && item.btns.length > 0"
          :label="item.label"
          :width="item.width"
          :min-width="item.minWidth"
          :fixed="item.fixed"
        >
          <template #default="{ row, $index }">
            <el-button
              v-for="btn in item.btns"
              :key="btn.label"
              :type="btn.type"
              link
              @click="btn.click(row, $index)"
            >
              {{ btn.label }}
            </el-button>
          </template>
        </el-table-column>
        <el-table-column
          v-else
          :label="item.label"
          :width="item.width"
          :min-width="item.minWidth"
          :fixed="item.fixed"
          show-overflow-tooltip
        >
          <template #default="scope">
            <slot :name="item.prop" :row="scope.row" :index="scope.$index">
              {{ displayValue(scope.row, item.prop) }}
            </slot>
          </template>
        </el-table-column>
      </template>
    </el-table>
    <el-pagination
      background
      layout="total, sizes, prev, pager, next, jumper"
      :total="pageData.total"
      :page-size="pageData.pageSize"
      :page-sizes="[10, 20, 50, 100]"
      :current-page="pageData.pageIndex"
      @current-change="handleCurrentChange"
      @size-change="handleSizeChange"
    />
  </div>
</template>

<script setup lang="ts">
import { ElButton, ElPagination, ElTable, ElTableColumn, vLoading } from 'element-plus'
import type { PageData, TableColumn } from './types'

defineProps<{
  tableColumns: TableColumn[]
  tableData: Record<string, unknown>[]
  pageData: PageData
  loading?: boolean
}>()

const emit = defineEmits<{
  pageChange: [page: number]
  sizeChange: [size: number]
}>()

function displayValue(row: Record<string, unknown>, prop: string) {
  const value = row?.[prop]
  if (typeof value === 'boolean') return value ? '启用' : '禁用'
  return value === null || value === undefined || value === '' ? '—' : String(value)
}

function handleCurrentChange(page: number) {
  emit('pageChange', page)
}

function handleSizeChange(size: number) {
  emit('sizeChange', size)
}
</script>
