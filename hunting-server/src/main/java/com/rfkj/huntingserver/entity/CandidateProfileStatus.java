package com.rfkj.huntingserver.entity;

/**
 * 候选人画像的抽取状态。
 *
 * <p>画像由 LLM 对采集脚本回传的渠道结构化字段做归一化产出，hunting-service 不解析简历正文。
 * {@link #SKIPPED} 表示脚本没有回传可用于推断的字段，这类候选人只能被最低级别（L4）匹配命中。</p>
 */
public final class CandidateProfileStatus {

    /** 等待抽取。 */
    public static final String PENDING = "PENDING";
    /** 抽取成功，标量列与标签子表已写入。 */
    public static final String DONE = "DONE";
    /** 抽取失败（次数耗尽），原因见 profile_error。 */
    public static final String FAILED = "FAILED";
    /** 无可推断的输入，跳过抽取。 */
    public static final String SKIPPED = "SKIPPED";

    private CandidateProfileStatus() {
    }
}
