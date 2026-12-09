package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.EdgeNodeForm;
import com.rfkj.huntingserver.dto.OptionDto;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class EdgeNodeCrudService {

    private final EdgeNodeRepo edgeNodeRepo;

    @Transactional(readOnly = true)
    public List<OptionDto> options() {
        return edgeNodeRepo.findAll().stream()
                .map(node -> new OptionDto(node.getId(), node.getNodeName()))
                .toList();
    }

    @Transactional(readOnly = true)
    public EdgeNodeForm detail(Integer id) {
        return EdgeNodeForm.of(findById(id));
    }

    public EdgeNodeForm create(EdgeNodeForm form) {
        EdgeNode node = new EdgeNode();
        apply(node, form, true);
        return EdgeNodeForm.of(edgeNodeRepo.save(node));
    }

    public EdgeNodeForm update(Integer id, EdgeNodeForm form) {
        EdgeNode node = findById(id);
        apply(node, form, false);
        return EdgeNodeForm.of(edgeNodeRepo.save(node));
    }

    public void delete(Integer id) {
        edgeNodeRepo.delete(findById(id));
    }

    private EdgeNode findById(Integer id) {
        return edgeNodeRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("节点不存在，可能已被删除"));
    }

    private void apply(EdgeNode node, EdgeNodeForm form, boolean creating) {
        node.setNodeName(CrudValidation.requireText(form.nodeName(), "节点名称"));
        node.setNodeUrl(CrudValidation.normalize(form.nodeUrl()));
        if (StringUtils.hasText(form.nodeToken())) {
            node.setNodeToken(form.nodeToken().trim());
        } else if (creating) {
            node.setNodeToken(null);
        }
        node.setLastActiveTime(CrudValidation.parseDate(form.lastActiveTime(), "最后活跃时间"));
    }
}
