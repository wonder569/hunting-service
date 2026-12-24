package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ChannelService {

    private final ChannelRepo channelRepo;
    private final AccountRepo accountRepo;

    public ChannelService(ChannelRepo channelRepo, AccountRepo accountRepo) {
        this.channelRepo = channelRepo;
        this.accountRepo = accountRepo;
    }

    @Transactional(readOnly = true)
    public PageResult<Channel> page(Map<String, String> params) {
        String channelName = PageSupport.text(params, "channelName");
        String channelUrl = PageSupport.text(params, "channelUrl");
        String loginType = PageSupport.text(params, "loginType");
        Specification<Channel> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("channelName"), channelName);
            PageSupport.addLike(cb, predicates, root.get("channelUrl"), channelUrl);
            PageSupport.addLike(cb, predicates, root.get("loginType"), loginType);
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(channelRepo.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public Channel findById(Integer id) {
        return channelRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("渠道不存在，可能已被删除"));
    }

    @Transactional
    public Channel create(Channel input) {
        validate(input);
        input.setId(null);
        input.setChannelName(input.getChannelName().trim());
        input.setChannelUrl(input.getChannelUrl().trim());
        if (input.getWeight() == null) {
            input.setWeight(5);
        }
        return channelRepo.save(input);
    }

    @Transactional
    public Channel update(Integer id, Channel input) {
        Channel existing = findById(id);
        validate(input);
        String channelUrl = input.getChannelUrl().trim();
        String existingChannelUrl = existing.getChannelUrl() == null
                ? "" : existing.getChannelUrl().trim();
        if (!channelUrl.equals(existingChannelUrl)) {
            throw ApiException.conflict("渠道 URL 创建后不可修改，请删除后重建");
        }
        existing.setChannelName(input.getChannelName().trim());
        existing.setLoginType(input.getLoginType());
        existing.setChannelDesc(input.getChannelDesc());
        if (input.getWeight() != null) {
            existing.setWeight(input.getWeight());
        }
        return channelRepo.save(existing);
    }

    @Transactional
    public void delete(Integer id) {
        Channel existing = findById(id);
        if (accountRepo.existsByRelateChannel(id)) {
            throw ApiException.conflict("该渠道下仍有关联账号，请先删除或迁移账号");
        }
        channelRepo.delete(existing);
    }

    private void validate(Channel input) {
        if (input == null) {
            throw ApiException.badRequest("渠道信息不能为空");
        }
        String name = input.getChannelName() == null ? "" : input.getChannelName().trim();
        if (name.isEmpty()) {
            throw ApiException.badRequest("渠道名称不能为空");
        }
        if (name.length() > 120) {
            throw ApiException.badRequest("渠道名称不能超过 120 个字符");
        }
        String url = input.getChannelUrl() == null ? "" : input.getChannelUrl().trim();
        if (url.isEmpty()) {
            throw ApiException.badRequest("渠道 URL 不能为空，用于生成浏览器 Profile 目录");
        }
        if (url.length() > 255) {
            throw ApiException.badRequest("渠道 URL 不能超过 255 个字符");
        }
        // 保留用户填写的完整首页地址：节点工具需要它打开页面，资源键只取 host，不改写原始 URL
        String candidate = url.contains("://") ? url : "https://" + url;
        String host;
        try {
            host = URI.create(candidate).getHost();
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("渠道 URL 格式非法：" + url);
        }
        if (host == null || host.isBlank()) {
            throw ApiException.badRequest("渠道 URL 必须包含域名，例如 https://rd6.zhaopin.com");
        }
        if (input.getWeight() != null && input.getWeight() < 0) {
            throw ApiException.badRequest("渠道权重不能小于 0");
        }
    }
}
