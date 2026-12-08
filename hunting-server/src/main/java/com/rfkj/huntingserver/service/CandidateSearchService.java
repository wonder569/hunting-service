package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.TalentHuntingDTO;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.thirdplatfom.NodeMcpClientFactory;
import com.rfkj.huntingserver.utils.JSONUtil;
import com.rfkj.huntingserver.utils.NetUtil;
import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.stereotype.Service;

/**
 * 候选人筛选
 */

@Service
public class CandidateSearchService {


    private final TaskRepo taskRepo;
    private final NodeMcpClientFactory clientFactory;

    public CandidateSearchService(TaskRepo taskRepo,
                                  NodeMcpClientFactory clientFactory) {
        this.taskRepo = taskRepo;
        this.clientFactory = clientFactory;
    }

    /*
    业务执行说明
    1. 解析出渠道参数，生成对应渠道的查询参数
    2. 打开对应渠道的候选人查找菜单
    3. 输入查询条件
    4. 查看候选人列表
    5. 列表取recruitmentCount个，逐个打开详情获取详情信息，每完成一个就更新下进度，上传一个文件
     */
    public void runJob(
            String taskId,
            String channelUrl,
            String accountNumber,
            String nodeUrl,
            String nodeToken,
            int recruitmentCount) {
        McpSyncClient client = clientFactory.getOrCreate(nodeUrl, nodeToken);
        String host = NetUtil.getHost(channelUrl);
        String toolPrefixKey = host.replace(".", "_");


    }
}
