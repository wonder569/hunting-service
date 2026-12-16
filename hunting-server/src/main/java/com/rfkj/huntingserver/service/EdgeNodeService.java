package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class EdgeNodeService {

    private final EdgeNodeRepo edgeNodeRepo;
    private final AccountRepo accountRepo;

    public EdgeNodeService(EdgeNodeRepo edgeNodeRepo, AccountRepo accountRepo) {
        this.edgeNodeRepo = edgeNodeRepo;
        this.accountRepo = accountRepo;
    }

    public EdgeNode findByAccountAndChannel(String account,String channel){
        return edgeNodeRepo.findByAccountAndChannel(account,channel);
    }

    @Transactional(readOnly = true)
    public PageResult<EdgeNode> page(Map<String, String> params) {
        String nodeName = PageSupport.text(params, "nodeName");
        String nodeUrl = PageSupport.text(params, "nodeUrl");
        Specification<EdgeNode> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("nodeName"), nodeName);
            PageSupport.addLike(cb, predicates, root.get("nodeUrl"), nodeUrl);
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(edgeNodeRepo.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public EdgeNode findById(Integer id) {
        return edgeNodeRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("节点不存在，可能已被删除"));
    }

    @Transactional
    public EdgeNode create(EdgeNode input) {
        validate(input, true);
        String apiKey = input.getApiKey().trim();
        if (edgeNodeRepo.existsByApiKey(apiKey)) {
            throw ApiException.conflict("API Key 已被其他节点使用");
        }
        input.setId(null);
        input.setNodeName(input.getNodeName().trim());
        input.setNodeUrl(input.getNodeUrl().trim());
        input.setApiKey(apiKey);
        input.setLastActiveTime(null);
        return edgeNodeRepo.save(input);
    }

    @Transactional
    public EdgeNode update(Integer id, EdgeNode input) {
        EdgeNode existing = findById(id);
        validate(input, false);
        String apiKey = input.getApiKey();
        if (apiKey != null && !apiKey.isBlank()) {
            apiKey = apiKey.trim();
            if (edgeNodeRepo.existsByApiKeyAndIdNot(apiKey, id)) {
                throw ApiException.conflict("API Key 已被其他节点使用");
            }
            existing.setApiKey(apiKey);
        }
        existing.setNodeName(input.getNodeName().trim());
        existing.setNodeUrl(input.getNodeUrl().trim());
        return edgeNodeRepo.save(existing);
    }

    @Transactional
    public void delete(Integer id) {
        EdgeNode existing = findById(id);
        if (accountRepo.existsByRelateEdgeNode(id)) {
            throw ApiException.conflict("该节点下仍有关联账号，请先删除或迁移账号");
        }
        edgeNodeRepo.delete(existing);
    }

    private void validate(EdgeNode input, boolean creating) {
        if (input == null) {
            throw ApiException.badRequest("节点信息不能为空");
        }
        String nodeName = input.getNodeName() == null ? "" : input.getNodeName().trim();
        if (nodeName.isEmpty()) {
            throw ApiException.badRequest("节点名称不能为空");
        }
        if (nodeName.length() > 120) {
            throw ApiException.badRequest("节点名称不能超过 120 个字符");
        }
        String nodeUrl = input.getNodeUrl() == null ? "" : input.getNodeUrl().trim();
        if (nodeUrl.isEmpty()) {
            throw ApiException.badRequest("节点 URL 不能为空");
        }
        String apiKey = input.getApiKey() == null ? "" : input.getApiKey().trim();
        if (creating && apiKey.isEmpty()) {
            throw ApiException.badRequest("节点 API Key 不能为空");
        }
        if (apiKey.length() > 255) {
            throw ApiException.badRequest("节点 API Key 不能超过 255 个字符");
        }
    }
}
