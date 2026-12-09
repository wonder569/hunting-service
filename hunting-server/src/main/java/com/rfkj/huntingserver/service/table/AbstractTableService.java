package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * DataTables 服务端分页查询骨架。
 * <p>
 * 只负责查询机制：全局搜索（OR）-> 表单查询项/列搜索（AND）-> 排序（白名单）-> 分页 -> DTO 映射。
 * 每个实体各自实现 {@link #repository()} / {@link #searchFields()} /
 * {@link #sortableFields()} / {@link #mapper()}，按需覆盖 {@link #filterFields()}。
 *
 * @param <E>  实体
 * @param <ID> 主键
 * @param <R>  同时具备 JpaRepository 与 JpaSpecificationExecutor 的仓库
 * @param <D>  列表 DTO
 */
public abstract class AbstractTableService<E, ID,
        R extends JpaRepository<E, ID> & JpaSpecificationExecutor<E>, D> {

    protected abstract R repository();

    /** 参与全局搜索的实体属性（仅字符串字段） */
    protected abstract List<String> searchFields();

    /** 列 data -> 实体属性名，同时充当排序白名单 */
    protected abstract Map<String, String> sortableFields();

    /** 页面表单查询项 -> 实体属性名（白名单，防止任意字段注入） */
    protected Map<String, String> filterFields() {
        return Map.of();
    }

    /** 实体 -> DTO */
    protected abstract Function<E, D> mapper();

    /** 无排序参数时的默认字段 */
    protected String defaultSortField() {
        return "id";
    }

    @Transactional(readOnly = true)
    public DataTableResponse<D> search(DataTableRequest request) {
        R repo = repository();
        Specification<E> spec = buildSpec(request);
        Page<E> page = repo.findAll(spec, PageRequest.of(
                request.page(),
                request.size(),
                request.toSort(sortableFields(), defaultSortField())));
        List<D> data = page.getContent().stream().map(mapper()).toList();
        return DataTableResponse.of(request.getDraw(), repo.count(), page.getTotalElements(), data);
    }

    private Specification<E> buildSpec(DataTableRequest request) {
        List<String> searchable = searchFields();
        Map<String, String> filters = filterFields();
        return (root, query, cb) -> {
            List<Predicate> and = new ArrayList<>();

            String keyword = request.keyword();
            if (StringUtils.hasText(keyword) && !searchable.isEmpty()) {
                String like = "%" + keyword.toLowerCase(Locale.ROOT) + "%";
                List<Predicate> or = new ArrayList<>(searchable.size());
                for (String field : searchable) {
                    or.add(cb.like(cb.lower(root.get(field).as(String.class)), like));
                }
                and.add(cb.or(or.toArray(new Predicate[0])));
            }

            // 页面表单查询项
            request.getFilters().forEach((name, value) -> {
                String field = filters.get(name);
                if (field != null && StringUtils.hasText(value)) {
                    and.add(filterPredicate(root, cb, field, value));
                }
            });

            // DataTables 列搜索（供列头筛选或外部调用，当前页面表单走 filters）
            if (request.getColumns() != null) {
                for (DataTableRequest.Column column : request.getColumns()) {
                    if (column.getSearchValue() == null || column.getSearchValue().isBlank()) {
                        continue;
                    }
                    if (column.getData() == null) {
                        continue;
                    }
                    String field = sortableFields().get(column.getData());
                    if (field != null) {
                        and.add(filterPredicate(root, cb, field, column.getSearchValue()));
                    }
                }
            }

            return and.isEmpty() ? cb.conjunction() : cb.and(and.toArray(new Predicate[0]));
        };
    }

    /** 字符串模糊匹配；布尔/数字精确匹配。 */
    private Predicate filterPredicate(Root<E> root, CriteriaBuilder cb, String field, String value) {
        Class<?> type = root.get(field).getJavaType();
        if (type == Boolean.class || type == boolean.class) {
            return cb.equal(root.get(field), Boolean.parseBoolean(value));
        }
        try {
            if (type == Integer.class || type == int.class) {
                return cb.equal(root.get(field), Integer.valueOf(value));
            }
            if (type == Long.class || type == long.class) {
                return cb.equal(root.get(field), Long.valueOf(value));
            }
            if (type == Short.class || type == short.class) {
                return cb.equal(root.get(field), Short.valueOf(value));
            }
            if (type == Byte.class || type == byte.class) {
                return cb.equal(root.get(field), Byte.valueOf(value));
            }
            if (type == Double.class || type == double.class) {
                return cb.equal(root.get(field), Double.valueOf(value));
            }
            if (type == Float.class || type == float.class) {
                return cb.equal(root.get(field), Float.valueOf(value));
            }
            if (type == BigDecimal.class) {
                return cb.equal(root.get(field), new BigDecimal(value));
            }
        } catch (NumberFormatException e) {
            return cb.disjunction();
        }
        return cb.like(cb.lower(root.get(field).as(String.class)),
                "%" + value.toLowerCase(Locale.ROOT) + "%");
    }
}
