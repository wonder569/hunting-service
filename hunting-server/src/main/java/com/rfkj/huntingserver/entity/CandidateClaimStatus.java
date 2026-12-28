package com.rfkj.huntingserver.entity;

/**
 * 结果集（候选人）的抢占状态。
 *
 * <p>一个候选人只能被消费一次，因此 {@link #REPLIED} 是终态；
 * {@link #RELEASED} 表示抢占后回传始终失败、从未被上游成功接收，可以重新回到
 * {@link #AVAILABLE} 供其他任务匹配（由补偿任务负责改回）。</p>
 */
public final class CandidateClaimStatus {

    /** 可被匹配抢占。 */
    public static final String AVAILABLE = "AVAILABLE";
    /** 已被某个寻人任务抢占，等待或正在回传上游。 */
    public static final String CLAIMED = "CLAIMED";
    /** 已成功上传至上游平台（拿到 asset_id），终态。 */
    public static final String REPLIED = "REPLIED";
    /** 抢占后回传失败次数耗尽，已释放回可用池的中间标记。 */
    public static final String RELEASED = "RELEASED";
    /** 超过保留期（默认三个月）未被消费。 */
    public static final String EXPIRED = "EXPIRED";
    /** 人工判定不可用。 */
    public static final String REJECTED = "REJECTED";

    private CandidateClaimStatus() {
    }
}
