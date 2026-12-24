package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.mcpclient.NodeMcpClients;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 节点心跳：定期调用各节点的 {@code health-check}，成功即回写 {@code t_edge_node.last_active_time}。
 *
 * <p>没有心跳时该字段永远是种子数据里的值，前端与脚本都无法判断节点是否在线。
 * 工具调用与工具清单读取也会回写活跃时间（见 NodeMcpClients），心跳只负责「空闲时也保持可见」。</p>
 *
 * <p>探测放在独立的单线程执行器上，不占用 Spring 调度线程池：MCP 请求超时默认 600 秒，
 * 一个挂死的节点若跑在共享池里会拖住任务队列调度与 Quartz 对账。
 * 上一轮探测未结束时本轮直接跳过，避免堆积。</p>
 */
@Component
public class NodeHeartbeat {

    private static final Logger log = LoggerFactory.getLogger(NodeHeartbeat.class);

    private final EdgeNodeRepo nodes;
    private final NodeMcpClients nodeClients;
    private final AtomicBoolean probing = new AtomicBoolean();

    @Value("${app.node-heartbeat.enabled:true}")
    private boolean enabled;

    private ExecutorService probe;

    public NodeHeartbeat(EdgeNodeRepo nodes, NodeMcpClients nodeClients) {
        this.nodes = nodes;
        this.nodeClients = nodeClients;
    }

    @PostConstruct
    void start() {
        this.probe = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "node-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void stop() {
        if (probe != null) {
            probe.shutdownNow();
        }
    }

    @Scheduled(fixedDelayString = "${app.node-heartbeat.interval-ms:60000}",
            initialDelayString = "${app.node-heartbeat.initial-delay-ms:20000}")
    public void beat() {
        if (!enabled || probe == null || !probing.compareAndSet(false, true)) {
            return;
        }
        try {
            probe.submit(() -> {
                try {
                    probeAll();
                } catch (RuntimeException e) {
                    log.warn("节点心跳轮次失败", e);
                } finally {
                    probing.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            probing.set(false);
        }
    }

    private void probeAll() {
        List<EdgeNode> all = nodes.findAll();
        int online = 0;
        for (EdgeNode node : all) {
            if (node.getId() == null) {
                continue;
            }
            if (nodeClients.isHealthy(node.getId())) {
                online++;
            }
        }
        log.debug("节点心跳完成：{}/{} 在线", online, all.size());
    }
}