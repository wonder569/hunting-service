package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EdgeNodeService extends AbstractCrudService<EdgeNode> {
    private final AccountRepo accountRepo;

    public EdgeNodeService(EdgeNodeRepo repository, AccountRepo accountRepo) {
        super(repository, repository, EdgeNode.class, EdgeNode::setId, "id", "nodeName", "nodeUrl");
        this.accountRepo = accountRepo;
    }

    @Override
    protected EdgeNode merge(EdgeNode current, EdgeNode replacement) {
        if (replacement.getNodeToken() == null || replacement.getNodeToken().isBlank()) {
            replacement.setNodeToken(current.getNodeToken());
        }
        return replacement;
    }

    @Override
    @Transactional
    public void delete(Integer id) {
        if (accountRepo.existsByRelateEdgeNode(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "节点仍关联账号，不能删除");
        }
        super.delete(id);
    }
}
