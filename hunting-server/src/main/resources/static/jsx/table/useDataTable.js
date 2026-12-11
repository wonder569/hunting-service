/**
 * 服务端表格 Hook：封装 DataTables 协议（draw/start/length/search/order/columns/filters）
 * 与 DataTableResponse { draw, recordsTotal, recordsFiltered, data }。
 *
 * 用法：const dt = useDataTable(entity); <Table {...dt.tableProps} />
 */
import { apiFetch, buildDtParams, errorText } from '../core/http.js';
import { toast } from '../ui/message.js';

const { useCallback, useEffect, useRef, useState } = React;

const DEFAULT_PAGE_SIZE = 10;
const PAGE_SIZE_OPTIONS = [10, 25, 50, 100];

/** 参与 DataTables columns[] 参数的真实数据列（操作列等无 data 列除外）。 */
function dataColumns(entity) {
    return (entity.columns || []).filter(function (column) {
        return column.dataIndex && column.dataIndex !== 'actions';
    });
}

export function useDataTable(entity) {
    const [rows, setRows] = useState([]);
    const [total, setTotal] = useState(0);
    const [loading, setLoading] = useState(false);
    const [current, setCurrent] = useState(1);
    const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);
    const [sorter, setSorter] = useState(entity.defaultSort || null);
    const [filters, setFilters] = useState({});
    const [keyword, setKeyword] = useState('');
    const [reloadFlag, setReloadFlag] = useState(0);

    const drawRef = useRef(0);
    const mountedRef = useRef(true);
    useEffect(function () {
        mountedRef.current = true;
        return function () { mountedRef.current = false; };
    }, []);

    const fetchPage = useCallback(async function () {
        const columns = dataColumns(entity);
        const orderIndex = sorter
            ? columns.findIndex(function (column) { return column.dataIndex === sorter.field; })
            : -1;
        drawRef.current += 1;
        const draw = drawRef.current;
        setLoading(true);
        try {
            const params = buildDtParams({
                draw: draw,
                start: (current - 1) * pageSize,
                length: pageSize,
                search: keyword,
                filters: filters,
                columns: columns,
                order: orderIndex >= 0
                    ? { column: orderIndex, dir: sorter.order === 'ascend' ? 'asc' : 'desc' }
                    : null
            });
            const payload = await apiFetch(entity.dtUrl + '?' + params.toString());
            if (!mountedRef.current || draw !== drawRef.current) {
                return; // 过期响应，忽略
            }
            setRows(payload.data || []);
            setTotal(payload.recordsFiltered || 0);
        } catch (error) {
            if (mountedRef.current && error && error.status !== 401) {
                toast(errorText(error), 'error');
            }
        } finally {
            if (mountedRef.current) {
                setLoading(false);
            }
        }
    }, [entity, current, pageSize, sorter, filters, keyword, reloadFlag]);

    useEffect(function () {
        fetchPage();
    }, [fetchPage]);

    /** antd Table onChange（分页 / 排序）。 */
    const onTableChange = useCallback(function (pagination, tableFilters, tableSorter) {
        const sort = Array.isArray(tableSorter) ? tableSorter[0] : tableSorter;
        if (sort && sort.field && sort.order) {
            setSorter({ field: sort.field, order: sort.order });
        } else {
            setSorter(entity.defaultSort || null);
        }
        setCurrent(pagination.current);
        setPageSize(pagination.pageSize);
    }, [entity]);

    /** 工具栏查询：合并筛选并回到第一页。 */
    const applyFilters = useCallback(function (values, nextKeyword) {
        setFilters(values || {});
        if (nextKeyword !== undefined) {
            setKeyword(nextKeyword);
        }
        setCurrent(1);
        setReloadFlag(function (flag) { return flag + 1; });
    }, []);

    /** 重置筛选。 */
    const resetFilters = useCallback(function () {
        setFilters({});
        setKeyword('');
        setCurrent(1);
        setReloadFlag(function (flag) { return flag + 1; });
    }, []);

    /** 刷新当前页；keepPaging=false 时回到第一页。 */
    const refresh = useCallback(function (keepPaging) {
        if (!keepPaging) {
            setCurrent(1);
        }
        setReloadFlag(function (flag) { return flag + 1; });
    }, []);

    const tableProps = {
        rowKey: 'id',
        loading: loading,
        dataSource: rows,
        columns: entity.columns,
        scroll: { x: 'max-content' },
        pagination: {
            current: current,
            pageSize: pageSize,
            total: total,
            showSizeChanger: true,
            pageSizeOptions: PAGE_SIZE_OPTIONS,
            showTotal: function (count) { return '共 ' + count + ' 条'; }
        },
        onChange: onTableChange
    };

    return {
        rows: rows, total: total, loading: loading,
        current: current, pageSize: pageSize,
        filters: filters, keyword: keyword, sorter: sorter,
        tableProps: tableProps,
        applyFilters: applyFilters, resetFilters: resetFilters, refresh: refresh
    };
}
