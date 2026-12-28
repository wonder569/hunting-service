package com.rfkj.huntingserver.gateway;

/**
 * 上游智能寻人平台的回传通道：进度回执 + 简历上传。
 *
 * <p>平台侧约定：所有响应都是 {@code {"code":0,"message":"ok","data":{...}}}，
 * <b>只有 {@code code == 0} 才算成功</b>，HTTP 200 但 code 非 0 一律按失败处理。
 * 这与本服务 {@code ResultDto} 的 code=200 语义相反，实现里不要复用同一套判定。</p>
 *
 * <p>接口只负责一次 HTTP 往返，不做重试、不做事务、不写库；重试与状态落库由
 * {@link com.rfkj.huntingserver.service.HuntingFulfillService} 负责。</p>
 */
public interface AgentPlatformGateway {

    /**
     * 接管/进度回执：POST {@code /talent-assets/smart-search/tasks/{taskId}/hunting-callback}。
     *
     * @param status queued（已接管）→ hunting（寻人中）→ completed / failed（终态）
     * @param reason 终态或异常时给平台展示的原因，可为 null
     */
    CallbackResult callback(String taskId, String status, Progress progress, String reason);

    /**
     * 简历上传：POST {@code /internal/hunting/tasks/{taskId}/candidates}，multipart/form-data。
     * 字段 source / external_id / name / source_url / file。
     */
    UploadResult uploadCandidate(String taskId, ResumeUpload upload);

    /** 回传通道是否可用（配置关闭时所有调用直接返回失败，不发请求）。 */
    boolean isEnabled();

    /** 回执状态常量。 */
    String STATUS_QUEUED = "queued";
    String STATUS_HUNTING = "hunting";
    String STATUS_COMPLETED = "completed";
    String STATUS_FAILED = "failed";

    /**
     * 进度三元组。
     *
     * @param targetCount 平台要求的目标人数（hunting_condition.metaData.recruitmentMax）
     * @param foundCount  已找到几份（抢占成功即计数，含后续上传失败的）
     * @param uploadedCount 平台已确认收到几份（拿到 asset_id 才计数）
     */
    record Progress(int targetCount, int foundCount, int uploadedCount) {
    }

    /**
     * 一份待上传的简历。本服务不解析简历内容，只把采集阶段落库的产物字节原样转发。
     *
     * @param source     渠道标识（平台示例是 boss 这类短码，取值由 CandidateService.resolveSourceCode 收口）
     * @param externalId 渠道稳定 ID，平台用它去重
     * @param name       候选人姓名
     * @param sourceUrl  候选人在线链接，可为 null
     * @param fileName   上传文件名，必须带扩展名（平台可能按扩展名白名单校验）
     * @param mimeType   文件 MIME
     * @param content    文件字节
     */
    record ResumeUpload(String source, String externalId, String name, String sourceUrl,
                        String fileName, String mimeType, byte[] content) {
    }

    /**
     * @param success   code == 0
     * @param retryable 网络异常/5xx/429 为 true；4xx 与业务 code 非 0 为 false（重试也不会变）
     * @param error     失败原因，成功时为 null
     */
    record CallbackResult(boolean success, boolean retryable, String error) {

        public static CallbackResult ok() {
            return new CallbackResult(true, false, null);
        }

        public static CallbackResult fail(boolean retryable, String error) {
            return new CallbackResult(false, retryable, error);
        }
    }

    /**
     * @param success     code == 0 且拿到 asset_id
     * @param assetId     平台资产 ID，写入 t_candidate.platform_asset_id
     * @param candidateId 平台候选人 ID，仅记录日志用
     * @param retryable   同 {@link CallbackResult}
     */
    record UploadResult(boolean success, String assetId, String candidateId, boolean retryable, String error) {

        public static UploadResult ok(String assetId, String candidateId) {
            return new UploadResult(true, assetId, candidateId, false, null);
        }

        public static UploadResult fail(boolean retryable, String error) {
            return new UploadResult(false, null, null, retryable, error);
        }
    }
}
