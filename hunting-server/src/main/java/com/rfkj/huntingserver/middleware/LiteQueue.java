package com.rfkj.huntingserver.middleware;


import com.rfkj.huntingserver.dto.JobResFile;
import com.rfkj.huntingserver.dto.JobStatus;
import com.rfkj.huntingserver.dto.QueueDTO;
import com.rfkj.huntingserver.thirdplatfom.HuntingPlatformClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

@Slf4j
@Service
public class LiteQueue {

    private final BlockingQueue<QueueDTO> queueList = new ArrayBlockingQueue<>(300);
    private static final QueueDTO STOP_SIGNAL = new QueueDTO();
    private final HuntingPlatformClient platformClient;

    public LiteQueue(final HuntingPlatformClient platformClient) {
        this.platformClient = platformClient;
    }

    public void putQueue(QueueDTO queueDTO) {
        queueList.add(queueDTO);
    }

    @PreDestroy
    public void shutdown() {
        try {
            queueList.put(STOP_SIGNAL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }


    /*
    状态回调：hunting-service 上报 queued、hunting、completed、failed 以及 progress/reason；
    文件上传：hunting-service 每爬取到一份 PDF、DOCX、TXT 等原始简历，就上传一次。
     */
    @PostConstruct
    public void startTransData() {
        Thread consumerThread = new Thread(() -> {
            while (true) {
                try {
                    // 如果队列为空，当前线程会在此处阻塞，直到有元素可用
                    QueueDTO queueDTO = queueList.take();
                    String enventType = queueDTO.getEventType();
                    if("STOP_TASK".equals(enventType))stopTask(queueDTO);
                    if("UPDATE_TASK_PROGRESS".equals(enventType)) updateTaskProgress(queueDTO);
                    if("UPLOAD_DATA".equals(enventType)) uploadData(queueDTO);
                    if(queueDTO.getEventType().isEmpty()) break;
                } catch (InterruptedException e) {
                    // 处理中断异常，通常用于优雅停止线程
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        });
        consumerThread.start();
    }

    public void stopTask(QueueDTO queueDTO) {
        String api = "/api/v1/talent-assets/smart-search/tasks/"+queueDTO.getTaskId()+"/hunting-callback";
        platformClient.post(api,queueDTO.getJobStatus(),JobStatus.class);
    }

    public void updateTaskProgress(QueueDTO queueDTO) {
        String api = "/api/v1/talent-assets/smart-search/tasks/"+queueDTO.getTaskId()+"/hunting-callback";
        platformClient.post(api,queueDTO.getJobStatus(),JobStatus.class);
    }

    public void uploadData(QueueDTO queueDTO) {
        String api = "/api/v1/internal/hunting/tasks/{task_id}/candidates";
        platformClient.post(api,queueDTO.getJobResFile(),JobResFile.class);
    }

}
