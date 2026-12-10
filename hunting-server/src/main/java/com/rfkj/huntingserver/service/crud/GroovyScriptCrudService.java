package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.GroovyScriptContentForm;
import com.rfkj.huntingserver.dto.GroovyScriptForm;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.event.GroovyScriptChangedEvent;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
@Transactional
public class GroovyScriptCrudService {

    private final GroovyScriptRepo groovyScriptRepo;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public GroovyScriptForm detail(Integer id) {
        return GroovyScriptForm.of(findById(id));
    }

    public GroovyScriptForm create(GroovyScriptForm form) {
        GroovyScript script = new GroovyScript();
        apply(script, form);
        GroovyScript saved = groovyScriptRepo.save(script);
        publish(GroovyScriptChangedEvent.ADD, saved);
        return GroovyScriptForm.of(saved);
    }

    public GroovyScriptForm update(Integer id, GroovyScriptForm form) {
        GroovyScript script = findById(id);
        apply(script, form);
        GroovyScript saved = groovyScriptRepo.save(script);
        publish(GroovyScriptChangedEvent.CHANGE, saved);
        return GroovyScriptForm.of(saved);
    }

    @Transactional(readOnly = true)
    public GroovyScriptContentForm content(Integer id) {
        return new GroovyScriptContentForm(findById(id).getScriptContent());
    }

    public GroovyScriptContentForm updateContent(Integer id, GroovyScriptContentForm form) {
        GroovyScript script = findById(id);
        String content = form.scriptContent();
        if (!StringUtils.hasText(content)) {
            throw ApiException.badRequest("脚本内容不能为空");
        }
        // 正文原样保存，不做 trim，避免破坏缩进和行尾内容
        script.setScriptContent(content);
        script.setMd5(md5(content));
        GroovyScript saved = groovyScriptRepo.save(script);
        publish(GroovyScriptChangedEvent.CHANGE, saved);
        return new GroovyScriptContentForm(saved.getScriptContent());
    }

    public void delete(Integer id) {
        GroovyScript script = findById(id);
        groovyScriptRepo.delete(script);
        eventPublisher.publishEvent(new GroovyScriptChangedEvent(
                GroovyScriptChangedEvent.REMOVE, script.getId(), script.getTitle(), script.getMd5()));
    }

    private void publish(String action, GroovyScript script) {
        eventPublisher.publishEvent(new GroovyScriptChangedEvent(
                action, script.getId(), script.getTitle(), script.getMd5()));
    }

    private GroovyScript findById(Integer id) {
        return groovyScriptRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("Groovy 脚本不存在，可能已被删除"));
    }

    private void apply(GroovyScript script, GroovyScriptForm form) {
        script.setTitle(CrudValidation.requireText(form.title(), "脚本标题"));
        script.setDescription(CrudValidation.normalize(form.description()));
        String version = CrudValidation.normalize(form.version());
        script.setVersion(version == null ? "1.0" : version);
        String activated = CrudValidation.normalize(form.activated());
        script.setActivated(activated == null ? "Y" : activated.toUpperCase());
        // 脚本正文由 /content 接口单独维护，此处不改动
    }

    private static String md5(String content) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 算法不可用", e);
        }
    }
}
