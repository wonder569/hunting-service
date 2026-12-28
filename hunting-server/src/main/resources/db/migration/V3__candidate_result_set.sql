-- 结果集（候选人）与上游平台回传链路。
--
-- 三件事：
--   1. t_candidate 补齐溯源、简历文件引用、抢占状态机与 LLM 画像列，使其能作为「结果集」被匹配消费；
--   2. 新增 t_hunting_upload 承载「一人只消费一次」的回传幂等与重试计数；
--   3. t_task 补齐平台回调状态与长任务补齐（fulfill）所需的退避字段。
--
-- 简历文件只以 URI 形式持有（截图 PNG 或下载的 PDF），hunting-service 不解析正文；
-- 画像来自采集脚本回传的渠道结构化字段（profile_raw_json），由 LLM 归一化，不读简历文件。

-- ---------------------------------------------------------------- t_candidate

ALTER TABLE t_candidate
    MODIFY candidate_description LONGTEXT COMMENT '候选人描述（渠道页面原文）',
    RENAME COLUMN candidate_last_chat_time TO legacy_last_chat_time;
ALTER TABLE t_candidate
    ADD candidate_last_chat_time DATETIME(6) DEFAULT NULL COMMENT '最近一次沟通时间，仅由聊天巡检任务维护';

UPDATE t_candidate
SET candidate_last_chat_time = CAST(TRIM(legacy_last_chat_time) AS DATETIME(6))
WHERE REGEXP_LIKE(TRIM(legacy_last_chat_time), '^[1-9][0-9]{3}-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01]) [0-2][0-9]:[0-5][0-9]:[0-5][0-9]$')
  AND CAST(SUBSTRING(TRIM(legacy_last_chat_time), 12, 2) AS UNSIGNED) <= 23
  AND CAST(SUBSTRING(TRIM(legacy_last_chat_time), 9, 2) AS UNSIGNED) <= DAY(LAST_DAY(CONCAT(LEFT(TRIM(legacy_last_chat_time), 7), '-01')));

ALTER TABLE t_candidate
    -- 渠道侧稳定 ID（如 51job 的 talentId/userId）。回传平台时作为 external_id，
    -- 与 candidate_source 一起构成去重键；缺失时该候选人无法安全去重，采集脚本应尽量给出。
    ADD external_id VARCHAR(128) DEFAULT NULL COMMENT '渠道候选人稳定 ID' AFTER unique_key,

    -- 溯源：数据由哪个渠道/账号/任务/执行段产生，出问题时可回放。
    ADD relate_channel INT DEFAULT NULL COMMENT '关联渠道 t_channel.id',
    ADD relate_account INT DEFAULT NULL COMMENT '关联账号 t_account.id',
    ADD source_task_id VARCHAR(255) DEFAULT NULL COMMENT '产生该数据的业务任务 taskId',
    ADD source_attempt_id BIGINT DEFAULT NULL COMMENT '产生该数据的执行段 t_task_attempt.id',

    -- 简历产物引用：uri 用于回传时取字节，file_name 用于命中本服务的内容寻址存储直接读本地文件。
    ADD resume_file_uri VARCHAR(512) DEFAULT NULL COMMENT '简历产物 URI（截图或下载的 PDF）',
    ADD resume_file_name VARCHAR(128) DEFAULT NULL COMMENT '内容寻址文件名 {sha256}.{ext}',
    ADD resume_mime_type VARCHAR(128) DEFAULT NULL COMMENT '简历产物 MIME',
    ADD resume_size BIGINT DEFAULT NULL COMMENT '简历产物字节数',

    -- 抢占状态机：一人只消费一次，REPLIED 为终态。
    ADD claim_status VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE/CLAIMED/REPLIED/RELEASED/EXPIRED/REJECTED',
    ADD claim_token VARCHAR(64) DEFAULT NULL COMMENT '抢占令牌，补偿任务据此判定归属',
    ADD claimed_at DATETIME(6) DEFAULT NULL COMMENT '抢占时刻，超时未回传由补偿任务处理',
    ADD reply_task_id VARCHAR(255) DEFAULT NULL COMMENT '抢占该候选人的寻人任务 taskId',
    ADD platform_asset_id VARCHAR(128) DEFAULT NULL COMMENT '平台上传成功后返回的 candidate_id/asset_id',

    -- LLM 画像：输入是脚本回传的渠道结构化字段，输出对齐 hunting_condition 的维度。
    ADD profile_status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/DONE/FAILED/SKIPPED',
    ADD profile_raw_json LONGTEXT COMMENT '采集脚本回传的渠道原始字段 JSON（LLM 输入）',
    ADD profile_raw_sha256 CHAR(64) DEFAULT NULL COMMENT '原始字段摘要，画像复用键',
    ADD profile_json LONGTEXT COMMENT 'LLM 归一化后的画像 JSON',
    ADD profile_age INT DEFAULT NULL,
    ADD profile_work_years INT DEFAULT NULL,
    ADD profile_gender VARCHAR(16) DEFAULT NULL,
    ADD profile_education VARCHAR(64) DEFAULT NULL,
    ADD profile_school_type VARCHAR(64) DEFAULT NULL,
    ADD profile_is_private_undergrad BIT(1) DEFAULT NULL COMMENT '是否民办本科，用于「不接受民办本科」这类否定条件',
    ADD profile_is_unified BIT(1) DEFAULT NULL COMMENT '是否统招',
    ADD profile_location VARCHAR(128) DEFAULT NULL,
    ADD profile_salary_min INT DEFAULT NULL COMMENT '候选人期望薪资下限',
    ADD profile_salary_max INT DEFAULT NULL COMMENT '候选人期望薪资上限',
    ADD profile_job_nature VARCHAR(64) DEFAULT NULL,
    ADD profile_job_search_status VARCHAR(64) DEFAULT NULL,
    ADD profile_model VARCHAR(64) DEFAULT NULL COMMENT '产出画像的模型名',
    ADD profile_extracted_at DATETIME(6) DEFAULT NULL,
    ADD profile_attempts INT NOT NULL DEFAULT 0,
    ADD profile_error TEXT COMMENT '最近一次抽取失败原因',

    ADD collected_at DATETIME(6) DEFAULT NULL COMMENT '采集时刻，新鲜度打分与三个月过期依据',
    ADD created_at DATETIME(6) DEFAULT NULL,
    ADD updated_at DATETIME(6) DEFAULT NULL;

-- 去重键：同一渠道下 external_id 唯一。external_id 为 NULL 的行不受约束（MySQL 允许多个 NULL）。
-- unique_key 只做查询索引不做唯一约束：历史数据可能已有重复，加唯一键会让迁移失败。
ALTER TABLE t_candidate
    ADD UNIQUE KEY uk_candidate_external (candidate_source, external_id),
    ADD KEY idx_candidate_unique_key (unique_key),
    ADD KEY idx_candidate_match (claim_status, collected_at),
    ADD KEY idx_candidate_profile (profile_status, id),
    ADD KEY idx_candidate_source_task (source_task_id),
    ADD KEY idx_candidate_resume_file (resume_file_name);

-- 数组型画像维度（skills / industries / expectedJobs / jobNature / education / schoolType / location）。
-- 用标签子表而不是 JSON_CONTAINS：可走索引、可用 EXISTS 拼进 Specification、可反查某维度下的候选人。
CREATE TABLE t_candidate_profile_tag (
    candidate_id INT          NOT NULL COMMENT 't_candidate.id',
    dim          VARCHAR(32)  NOT NULL COMMENT '维度名',
    tag_value    VARCHAR(128) NOT NULL COMMENT '归一化后的维度取值',
    PRIMARY KEY (candidate_id, dim, tag_value),
    KEY idx_profile_tag_lookup (dim, tag_value)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '候选人画像标签';

-- ---------------------------------------------------------------- 回传幂等

-- 平台的 candidates 上传接口是创建型，重复调用会产生重复资产；
-- hunting-callback 是状态型，可重复覆盖。两者幂等策略不同，本表只管前者。
CREATE TABLE t_hunting_upload (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    upload_key        VARCHAR(64)  NOT NULL COMMENT 'sha256(taskId, candidateId)，一人一次的去重键',
    task_id           VARCHAR(255) NOT NULL COMMENT '寻人任务 taskId',
    candidate_id      INT          NOT NULL COMMENT 't_candidate.id',
    status            VARCHAR(16)  NOT NULL COMMENT 'PENDING/SENDING/SENT/FAILED/UNKNOWN',
    attempts          INT          NOT NULL DEFAULT 0 COMMENT '已向平台发起上传次数',
    match_level       VARCHAR(8)   DEFAULT NULL COMMENT '命中该候选人时使用的降级级别 L1~L4',
    platform_asset_id VARCHAR(128) DEFAULT NULL COMMENT '平台返回的 candidate_id/asset_id',
    external_id       VARCHAR(128) DEFAULT NULL COMMENT '回传时使用的 external_id 快照',
    file_name         VARCHAR(128) DEFAULT NULL COMMENT '回传时使用的简历文件名快照',
    sent_at           DATETIME(6)  DEFAULT NULL,
    last_error        TEXT,
    created_at        DATETIME(6)  DEFAULT NULL,
    updated_at        DATETIME(6)  DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_hunting_upload_key (upload_key),
    KEY idx_hunting_upload_task (task_id, status),
    KEY idx_hunting_upload_candidate (candidate_id, status),
    KEY idx_hunting_upload_recovery (status, updated_at),
    KEY idx_hunting_upload_daily (status, sent_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '寻人结果回传记录';

-- ---------------------------------------------------------------- t_task

-- result_payload 原为 VARCHAR(255)，装不下任何有意义的结果摘要。
ALTER TABLE t_task MODIFY result_payload LONGTEXT COMMENT '任务结果';

ALTER TABLE t_task
    ADD callback_status VARCHAR(16) DEFAULT NULL COMMENT '最后一次成功回调的状态 queued/hunting/completed/failed',
    ADD callback_at DATETIME(6) DEFAULT NULL,
    ADD callback_error TEXT COMMENT '最近一次回调失败原因',
    ADD cancel_requested BIT(1) NOT NULL DEFAULT 0 COMMENT '平台下发 talent.hunting.cancelled 后置位',
    ADD fulfill_rounds INT NOT NULL DEFAULT 0 COMMENT '补齐轮次，长任务观测用',
    ADD last_fulfill_at DATETIME(6) DEFAULT NULL COMMENT '上一轮补齐时刻',
    ADD fulfill_backoff_seconds INT NOT NULL DEFAULT 300 COMMENT '下一轮补齐的退避秒数',
    ADD task_end_time DATETIME(6) DEFAULT NULL COMMENT 'hunting_condition.metaData.taskEndTime，到期即可结束',
    ADD last_match_level VARCHAR(8) DEFAULT NULL COMMENT '最近一次匹配使用的降级级别，用于观测回传质量退化',
    ADD KEY idx_task_fulfill (task_type, task_status);
