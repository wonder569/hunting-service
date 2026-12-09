package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.EdgeNodeDto;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 边缘节点列表数据源。
 */
@Service
@RequiredArgsConstructor
public class EdgeNodeTableService extends AbstractTableService<EdgeNode, Integer, EdgeNodeRepo, EdgeNodeDto> {

    private final EdgeNodeRepo edgeNodeRepo;

    @Override
    protected EdgeNodeRepo repository() {
        return edgeNodeRepo;
    }

    @Override
    protected List<String> searchFields() {
        return List.of("nodeName", "nodeUrl");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "nodeName", "nodeName",
                "nodeUrl", "nodeUrl",
                "lastActiveTime", "lastActiveTime"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return Map.of(
                "nodeName", "nodeName",
                "nodeUrl", "nodeUrl"
        );
    }

    @Override
    protected Function<EdgeNode, EdgeNodeDto> mapper() {
        return EdgeNodeDto::of;
    }
}
