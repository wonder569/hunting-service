package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.PageResponse;
import com.rfkj.huntingserver.entity.PlayBook;
import com.rfkj.huntingserver.repo.PlayBookRepo;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlayBookService extends AbstractCrudService<PlayBook> {
    private final PlayBookRepo repository;

    public PlayBookService(PlayBookRepo repository) {
        super(repository, repository, PlayBook.class, PlayBook::setId,
                "id", "title", "description", "detail", "relateChannel");
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public PageResponse<PlayBook> findPageByChannel(int page, int pageSize, String keyword, int channelId) {
        Specification<PlayBook> channelFilter =
                (root, query, builder) -> builder.equal(root.get("relateChannel"), channelId);
        Page<PlayBook> result = repository.findAll(
                channelFilter.and(createSearchSpecification(keyword)),
                PageRequest.of(page - 1, pageSize, Sort.by(Sort.Direction.ASC, "id")));
        return new PageResponse<>(result.getContent(), result.getTotalElements(), page, pageSize);
    }
}
