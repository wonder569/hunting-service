package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import jakarta.persistence.criteria.Predicate;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

public abstract class AbstractCrudService<T> {
    private final JpaRepository<T, Integer> repository;
    private final JpaSpecificationExecutor<T> specificationExecutor;
    private final Class<T> entityType;
    private final BiConsumer<T, Integer> idWriter;
    private final List<String> searchableFields;

    protected AbstractCrudService(
            JpaRepository<T, Integer> repository,
            JpaSpecificationExecutor<T> specificationExecutor,
            Class<T> entityType,
            BiConsumer<T, Integer> idWriter,
            String... searchableFields) {
        this.repository = repository;
        this.specificationExecutor = specificationExecutor;
        this.entityType = entityType;
        this.idWriter = idWriter;
        this.searchableFields = List.of(searchableFields);
    }

    @Transactional(readOnly = true)
    public PageResponse<T> findPage(int page, int pageSize, String keyword) {
        Page<T> result = specificationExecutor.findAll(
                createSearchSpecification(keyword),
                PageRequest.of(page - 1, pageSize, Sort.by(Sort.Direction.ASC, "id")));
        return new PageResponse<>(result.getContent(), result.getTotalElements(), page, pageSize);
    }

    protected Specification<T> createSearchSpecification(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return (root, query, builder) -> builder.conjunction();
        }

        String normalizedKeyword = keyword.trim().toLowerCase(Locale.ROOT);
        String pattern = "%" + normalizedKeyword
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_") + "%";
        return (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            for (String field : searchableFields) {
                Class<?> fieldType = findFieldType(field);
                if (fieldType == String.class) {
                    predicates.add(builder.like(
                            builder.lower(root.get(field).as(String.class)), pattern, '\\'));
                } else if (fieldType == Integer.class || fieldType == int.class) {
                    try {
                        predicates.add(builder.equal(root.get(field), Integer.valueOf(keyword.trim())));
                    } catch (NumberFormatException ignored) {
                        // Non-numeric keywords can still match text fields.
                    }
                } else if (fieldType == Boolean.class || fieldType == boolean.class) {
                    Boolean value = parseBooleanKeyword(normalizedKeyword);
                    if (value != null) {
                        predicates.add(builder.equal(root.get(field), value));
                    }
                }
            }
            return predicates.isEmpty() ? builder.disjunction() : builder.or(predicates.toArray(Predicate[]::new));
        };
    }

    private Class<?> findFieldType(String name) {
        try {
            Field field = entityType.getDeclaredField(name);
            return field.getType();
        } catch (NoSuchFieldException exception) {
            throw new IllegalStateException("Unknown searchable field " + name + " on " + entityType.getName(),
                    exception);
        }
    }

    private Boolean parseBooleanKeyword(String keyword) {
        return switch (keyword) {
            case "true", "启用" -> true;
            case "false", "禁用" -> false;
            default -> null;
        };
    }

    @Transactional(readOnly = true)
    public T findById(Integer id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "记录不存在"));
    }

    @Transactional
    public T create(T entity) {
        idWriter.accept(entity, null);
        return repository.save(entity);
    }

    @Transactional
    public T update(Integer id, T entity) {
        T current = findById(id);
        idWriter.accept(entity, id);
        return repository.save(merge(current, entity));
    }

    @Transactional
    public void delete(Integer id) {
        if (!repository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "记录不存在");
        }
        repository.deleteById(id);
    }

    protected T merge(T current, T replacement) {
        return replacement;
    }
}
