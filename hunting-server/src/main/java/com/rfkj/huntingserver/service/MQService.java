package com.rfkj.huntingserver.service;


import com.rfkj.huntingserver.dto.TalentHuntingDTO;
import com.rfkj.huntingserver.dto.TaskStatus;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.utils.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

@Slf4j
@Service
public class MQService {


    private final TaskRepo taskRepo;

    public MQService(TaskRepo taskRepo) {
        this.taskRepo = taskRepo;
    }

    /**
     * Agent platform 投递的消息 ConsumeResult 是投递响应的问题
     * 采用 ‌“记录 + 丢弃/隔离”‌ 的策略，向 RocketMQ 返回 ‌成功‌ 状态，以推进消费位点
     * 
     */
    public ConsumeResult handleHuntingMQMsg(MessageView message){
        try {
            TalentHuntingDTO huntingParamDto = JSONUtil.getFromMsgView(message, TalentHuntingDTO.class);
            String taskId = huntingParamDto.getPayload().getTaskId();
            String eventType = huntingParamDto.getEventType();
            if("talent.hunting.requested".equals(eventType)){
                Task taskObj = new Task();
                taskObj.setTaskId(taskId);
                taskObj.setParamsPayload(huntingParamDto.toString());
                taskObj.setTaskStatus(TaskStatus.PENDING.toString());
                taskRepo.save(taskObj);
            } else if("talent.hunting.cancelled".equals(eventType)){
//                huntingWorker.stopJob(taskId);
            }
            log.info("huntingParamDto:{}", huntingParamDto);
        } catch (JacksonException e) {
            log.error("JSON转换异常{}", e.getMessage());
        }
        return ConsumeResult.SUCCESS;
    }
}
