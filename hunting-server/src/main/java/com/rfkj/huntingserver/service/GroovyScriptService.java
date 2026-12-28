package com.rfkj.huntingserver.service;

import com.rfkj.huntingcommon.utils.CommonStringUtils;
import com.rfkj.huntingserver.dto.GroovyScriptForm;
import com.rfkj.huntingserver.dto.GroovyScriptListItem;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.event.GroovyScriptChangedEvent;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 节点工具脚本的管理与变更事件发布。
 *
 * <p>脚本库是全局的：增删改或启停后发布变更事件，事务提交后由同步服务推送到所有节点。
 * 脚本正文不做 trim，保留 Groovy 脚本的缩进和换行。</p>
 */
@Service
public class GroovyScriptService {

    private static final Set<String> GROUPS = Set.of("智联", "前程无忧", "BOSS直聘", "系统工具", "其他");

    private final GroovyScriptRepo scripts;
    private final ApplicationEventPublisher events;
    private final GroovyScriptValidator validator;

    public GroovyScriptService(GroovyScriptRepo scripts,
                               ApplicationEventPublisher events,
                               GroovyScriptValidator validator) {
        this.scripts = scripts;
        this.events = events;
        this.validator = validator;
    }

    @Transactional(readOnly = true)
    public PageResult<GroovyScriptListItem> page(Map<String, String> params) {
        String title = PageSupport.text(params, "title");
        String description = PageSupport.text(params, "description");
        String version = PageSupport.text(params, "version");
        String activated = PageSupport.text(params, "activated");
        String group = PageSupport.text(params, "group");
        if (group != null) {
            requireGroup(group);
        }
        Specification<GroovyScript> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("title"), title);
            PageSupport.addLike(cb, predicates, root.get("description"), description);
            PageSupport.addLike(cb, predicates, root.get("version"), version);
            if (activated != null) {
                predicates.add(cb.equal(root.get("activated"), activated.toUpperCase()));
            }
            if (group != null) {
                predicates.add(cb.equal(root.get("group"), group));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<GroovyScript> page = scripts.findAll(spec, PageSupport.pageRequest(params));
        List<GroovyScriptListItem> items = page.getContent().stream().map(GroovyScriptListItem::of).toList();
        return new PageResult<>(items, page.getTotalElements(), page.getNumber() + 1, page.getSize());
    }

    @Transactional(readOnly = true)
    public GroovyScriptForm detail(Integer id) {
        return GroovyScriptForm.of(findById(id));
    }

    @Transactional
    public GroovyScriptForm create(GroovyScriptForm form) {
        if (form == null) {
            throw ApiException.badRequest("工具脚本信息不能为空");
        }
        String title = requireTitle(form.title());
        if (scripts.existsByTitle(title)) {
            throw ApiException.conflict("脚本标题已存在：" + title);
        }
        String content = form.scriptContent();
        if (content == null || content.isBlank()) {
            throw ApiException.badRequest("Groovy 脚本正文不能为空");
        }
        validator.validate(content);
        String version = form.version() == null || form.version().isBlank()
                ? "1.0" : form.version().trim();
        if (version.length() > 64) {
            throw ApiException.badRequest("版本号不能超过 64 个字符");
        }
        GroovyScript script = new GroovyScript();
        if (form.group() != null) {
            script.setGroup(requireGroup(form.group()));
        }
        script.setTitle(title);
        script.setDescription(normalizeDescription(form.description()));
        script.setVersion(version);
        script.setActivated(normalizeActivated(form.activated(), "Y"));
        script.setScriptContent(content);
        script.setMd5(CommonStringUtils.md5(content));
        GroovyScript saved = scripts.saveAndFlush(script);
        publish(GroovyScriptChangedEvent.UPSERT, saved);
        return GroovyScriptForm.of(saved);
    }

    @Transactional
    public GroovyScriptForm update(Integer id, GroovyScriptForm form) {
        if (form == null) {
            throw ApiException.badRequest("工具脚本信息不能为空");
        }
        GroovyScript script = findById(id);
        if (form.group() != null) {
            script.setGroup(requireGroup(form.group()));
        }
        if (form.title() != null) {
            String title = requireTitle(form.title());
            if (!title.equals(script.getTitle()) && scripts.existsByTitleAndIdNot(title, id)) {
                throw ApiException.conflict("脚本标题已存在：" + title);
            }
            script.setTitle(title);
        }
        if (form.description() != null) {
            script.setDescription(normalizeDescription(form.description()));
        }
        if (form.version() != null) {
            String version = form.version().isBlank() ? "1.0" : form.version().trim();
            if (version.length() > 64) {
                throw ApiException.badRequest("版本号不能超过 64 个字符");
            }
            script.setVersion(version);
        }
        if (form.activated() != null && !form.activated().isBlank()) {
            script.setActivated(normalizeActivated(form.activated(), script.getActivated()));
        }
        if (form.scriptContent() != null) {
            if (form.scriptContent().isBlank()) {
                throw ApiException.badRequest("Groovy 脚本正文不能为空");
            }
            validator.validate(form.scriptContent());
            script.setScriptContent(form.scriptContent());
            script.setMd5(CommonStringUtils.md5(form.scriptContent()));
        }
        GroovyScript saved = scripts.saveAndFlush(script);
        publish(GroovyScriptChangedEvent.UPSERT, saved);
        return GroovyScriptForm.of(saved);
    }

    @Transactional
    public GroovyScriptForm toggle(Integer id) {
        GroovyScript script = findById(id);
        script.setActivated("Y".equalsIgnoreCase(script.getActivated()) ? "N" : "Y");
        GroovyScript saved = scripts.saveAndFlush(script);
        publish(GroovyScriptChangedEvent.UPSERT, saved);
        return GroovyScriptForm.of(saved);
    }

    @Transactional
    public void delete(Integer id) {
        GroovyScript script = findById(id);
        scripts.delete(script);
        publish(GroovyScriptChangedEvent.REMOVE, script);
    }

    @Transactional(readOnly = true)
    public GroovyScript findById(Integer id) {
        return scripts.findById(id)
                .orElseThrow(() -> ApiException.notFound("工具脚本不存在，可能已被删除"));
    }

    private void publish(String action, GroovyScript script) {
        events.publishEvent(GroovyScriptChangedEvent.of(action, script));
    }

    private static String requireTitle(String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest("脚本标题不能为空");
        }
        String title = value.trim();
        if (title.length() > 255) {
            throw ApiException.badRequest("脚本标题不能超过 255 个字符");
        }
        return title;
    }

    private static String normalizeDescription(String value) {
        if (value == null) {
            return null;
        }
        String description = value.trim();
        if (description.length() > 1000) {
            throw ApiException.badRequest("脚本描述不能超过 1000 个字符");
        }
        return description.isEmpty() ? null : description;
    }

    private static String requireGroup(String value) {
        String group = value.trim();
        if (!GROUPS.contains(group)) {
            throw ApiException.badRequest("工具脚本分组无效");
        }
        return group;
    }

    private static String normalizeActivated(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String normalized = value.trim().toUpperCase();
        if (!"Y".equals(normalized) && !"N".equals(normalized)) {
            throw ApiException.badRequest("激活状态只能是 Y 或 N");
        }
        return normalized;
    }

}
