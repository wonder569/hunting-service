-- 基线迁移：一次性建立服务端全部表结构（业务实体表 + Quartz JDBC JobStore 表）。
--
-- 约定：
--   * 已有数据库由 spring.flyway.baseline-on-migrate=true + baseline-version=1 跳过本脚本，
--     只执行后续增量迁移；空库才会真正执行本脚本。
--   * 本脚本与 entity 包中的 JPA 映射一一对应，spring.jpa.hibernate.ddl-auto=validate
--     在两种数据库上都应通过。
--   * 表结构变更一律新增 V2__xxx.sql 等增量脚本，禁止修改已发布的迁移文件。
--   * 历史遗留的无主列（t_account.profile_path、t_channel.profile_root_path、
--     t_edge_node.node_token）与孤儿表不在基线内，现存库保持原样，不做破坏性清理。

-- ---------------------------------------------------------------------------
-- 业务实体表
-- ---------------------------------------------------------------------------

CREATE TABLE t_account (
    id               INT          NOT NULL AUTO_INCREMENT,
    account_number   VARCHAR(255) NOT NULL COMMENT '账号',
    account_password VARCHAR(255) DEFAULT NULL COMMENT '账号密码',
    account_username VARCHAR(255) DEFAULT NULL COMMENT '账号持有人',
    account_desc     VARCHAR(255) DEFAULT NULL COMMENT '账号描述',
    chat_props       INT          DEFAULT NULL COMMENT '聊天道具数量',
    relate_channel   INT          NOT NULL COMMENT '关联的渠道',
    relate_edge_node INT          NOT NULL COMMENT '关联的节点',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '渠道账号';

CREATE TABLE t_candidate (
    id                      INT          NOT NULL AUTO_INCREMENT,
    unique_key              VARCHAR(255) DEFAULT NULL COMMENT 'candidateName + candidateJob + candidateSource',
    candidate_source        VARCHAR(255) DEFAULT NULL COMMENT '候选人来源渠道',
    candidate_name          VARCHAR(255) DEFAULT NULL COMMENT '候选人名称',
    candidate_job           VARCHAR(255) DEFAULT NULL COMMENT '候选人职位',
    candidate_description   VARCHAR(255) DEFAULT NULL COMMENT '候选人描述',
    candidate_resume        VARCHAR(255) DEFAULT NULL COMMENT '简历',
    candidate_online_link   VARCHAR(255) DEFAULT NULL COMMENT '在线链接',
    candidate_contact       VARCHAR(255) DEFAULT NULL COMMENT '候选人联系方式',
    candidate_chat_status   VARCHAR(255) DEFAULT NULL COMMENT '沟通状态：已沟通/已获取简历/未回复',
    candidate_last_chat_time VARCHAR(255) DEFAULT NULL COMMENT '最近一次沟通时间',
    candidate_is_uploaded   BIT(1)       DEFAULT NULL COMMENT '是否已上传至平台',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '候选人';

CREATE TABLE t_channel (
    id           INT          NOT NULL AUTO_INCREMENT,
    channel_name VARCHAR(255) DEFAULT NULL COMMENT '渠道名称',
    channel_url  VARCHAR(255) DEFAULT NULL COMMENT '渠道 URL',
    login_type   VARCHAR(255) DEFAULT NULL COMMENT '登录类型：扫码/短信/密码',
    weight       INT          NOT NULL DEFAULT 5 COMMENT '渠道权重',
    channel_desc VARCHAR(255) DEFAULT NULL COMMENT '渠道描述',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '招聘渠道';

CREATE TABLE t_edge_node (
    id               INT          NOT NULL AUTO_INCREMENT,
    node_name        VARCHAR(255) DEFAULT NULL COMMENT '节点名称',
    node_url         VARCHAR(255) DEFAULT NULL COMMENT '节点 URL',
    endpoint         VARCHAR(255) DEFAULT NULL COMMENT '节点 MCP 端点路径',
    api_key          VARCHAR(255) DEFAULT NULL COMMENT '节点 MCP 端点 API Key',
    last_active_time DATETIME(6)  DEFAULT NULL COMMENT '最近一次心跳/调用时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '执行节点';

CREATE TABLE t_groovy_script (
    id             INT           NOT NULL AUTO_INCREMENT,
    title          VARCHAR(255)  DEFAULT NULL COMMENT '标题',
    description    VARCHAR(1000) DEFAULT NULL COMMENT '描述',
    md5            VARCHAR(255)  DEFAULT NULL COMMENT '脚本内容 MD5',
    version        VARCHAR(255)  DEFAULT NULL COMMENT '版本号',
    activated      VARCHAR(255)  DEFAULT NULL COMMENT '是否激活',
    script_content LONGTEXT COMMENT 'Groovy 脚本内容',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '节点 Groovy 工具脚本';

CREATE TABLE t_task (
    id              INT          NOT NULL AUTO_INCREMENT,
    trace_id        VARCHAR(255) DEFAULT NULL COMMENT 'trace-id',
    task_id         VARCHAR(255) NOT NULL COMMENT '任务分配的 ID',
    idempotency_key VARCHAR(255) DEFAULT NULL COMMENT '业务幂等键',
    params_payload  LONGTEXT COMMENT '任务参数 JSON',
    mq_request_key  VARCHAR(64)  DEFAULT NULL COMMENT 'MQ 业务唯一键，防并发重复请求',
    jd_id           VARCHAR(255) DEFAULT NULL,
    owner_id        VARCHAR(255) DEFAULT NULL,
    source          VARCHAR(255) DEFAULT NULL,
    event_id        VARCHAR(255) DEFAULT NULL,
    result_payload  VARCHAR(255) DEFAULT NULL COMMENT '任务结果',
    task_type       VARCHAR(255) DEFAULT NULL COMMENT '任务类型',
    task_status     VARCHAR(255) DEFAULT NULL COMMENT '任务状态',
    target_count    INT          DEFAULT NULL COMMENT '目标上传数量',
    found_count     INT          DEFAULT NULL COMMENT '已找到数量',
    uploaded_count  INT          DEFAULT NULL COMMENT '已上传数量',
    PRIMARY KEY (id),
    -- 下列唯一约束由数据库兜底幂等，实体未声明，迁移中保留。
    UNIQUE KEY uk_task_task_id (task_id),
    UNIQUE KEY uk_task_idempotency_key (idempotency_key),
    UNIQUE KEY uk_task_mq_request_key (mq_request_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '任务表';

CREATE TABLE t_task_attempt (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    task_id           VARCHAR(255) NOT NULL,
    channel_id        INT          DEFAULT NULL,
    account_id        INT          DEFAULT NULL COMMENT '调度器绑定节点后写入的账号',
    node_id           INT          DEFAULT NULL COMMENT '调度器绑定的节点，占用期间不为空',
    status            VARCHAR(32)  NOT NULL COMMENT 'QUEUED/SUBMITTED/RUNNING/SUCCEEDED/FAILED',
    job_key           VARCHAR(128) DEFAULT NULL COMMENT '节点作业幂等键',
    job_id            VARCHAR(64)  DEFAULT NULL COMMENT '节点返回的作业 ID',
    tool_name         VARCHAR(255) NOT NULL,
    arguments_payload LONGTEXT COMMENT '传给节点工具的参数 JSON',
    result_payload    LONGTEXT COMMENT '节点返回结果',
    error_code        VARCHAR(64)  DEFAULT NULL,
    reason            LONGTEXT,
    submit_count      INT          DEFAULT NULL COMMENT '已向节点提交次数',
    priority          INT          DEFAULT NULL,
    queued_at         DATETIME(6)  DEFAULT NULL,
    submitted_at      DATETIME(6)  DEFAULT NULL,
    started_at        DATETIME(6)  DEFAULT NULL,
    last_poll_at      DATETIME(6)  DEFAULT NULL,
    ended_at          DATETIME(6)  DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_attempt_job_key (job_key),
    KEY idx_task_attempt_queue (status, priority, queued_at),
    KEY idx_task_attempt_node_status (node_id, status),
    KEY idx_task_attempt_task (task_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '任务执行段队列';

CREATE TABLE t_user (
    id       INT          NOT NULL AUTO_INCREMENT,
    username VARCHAR(255) DEFAULT NULL COMMENT '用户名',
    password VARCHAR(255) DEFAULT NULL COMMENT '密码',
    email    VARCHAR(255) DEFAULT NULL COMMENT '邮箱',
    phone    VARCHAR(255) DEFAULT NULL COMMENT '手机号',
    enabled  BIT(1)       DEFAULT NULL COMMENT '是否启用',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '控制台用户';

CREATE TABLE t_scheduled_task (
    id              INT          NOT NULL AUTO_INCREMENT,
    title           VARCHAR(120) NOT NULL,
    cron_expression VARCHAR(120) NOT NULL,
    time_zone       VARCHAR(64)  NOT NULL,
    enabled         BIT(1)       NOT NULL,
    script_content  LONGTEXT     NOT NULL,
    params_json     LONGTEXT,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Groovy 定时任务';

CREATE TABLE t_scheduled_task_log (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    task_id       INT         DEFAULT NULL,
    task_title    VARCHAR(120) DEFAULT NULL,
    trigger_type  VARCHAR(20) DEFAULT NULL COMMENT 'CRON / MANUAL',
    status        VARCHAR(20) DEFAULT NULL COMMENT 'RUNNING / SUCCESS / FAILED',
    started_at    DATETIME(6) DEFAULT NULL,
    finished_at   DATETIME(6) DEFAULT NULL,
    duration_ms   BIGINT      DEFAULT NULL,
    output        LONGTEXT,
    error_message LONGTEXT,
    PRIMARY KEY (id),
    KEY idx_task_log_task (task_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '定时任务执行日志';

CREATE TABLE t_rocketmq_inbox (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    dedup_key          VARCHAR(64)  NOT NULL,
    message_id         VARCHAR(256) NOT NULL,
    consumer_group     VARCHAR(255) NOT NULL,
    topic              VARCHAR(255) NOT NULL,
    tag                VARCHAR(255) DEFAULT NULL,
    message_keys       LONGTEXT,
    message_properties LONGTEXT,
    body               LONGBLOB     NOT NULL,
    delivery_attempt   INT          NOT NULL,
    received_at        DATETIME(6)  DEFAULT NULL,
    status             VARCHAR(255) DEFAULT NULL COMMENT 'RECEIVED 表示已可靠落库，不代表业务处理完成',
    event_id           VARCHAR(255) DEFAULT NULL,
    event_type         VARCHAR(255) DEFAULT NULL,
    event_version      INT          DEFAULT NULL,
    occurred_at        DATETIME(6)  DEFAULT NULL,
    task_id            VARCHAR(255) DEFAULT NULL,
    trace_id           VARCHAR(255) DEFAULT NULL,
    processing_note    VARCHAR(1000) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_mq_inbox_dedup (dedup_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'RocketMQ 收件箱（幂等落库）';

-- ---------------------------------------------------------------------------
-- Quartz JDBC JobStore（spring.quartz.jdbc.initialize-schema=never，由本迁移建表）
-- 建表顺序需满足外键依赖：JOB_DETAILS -> TRIGGERS -> 各触发器明细表。
-- ---------------------------------------------------------------------------

CREATE TABLE QRTZ_JOB_DETAILS (
    SCHED_NAME        VARCHAR(120) NOT NULL,
    JOB_NAME          VARCHAR(190) NOT NULL,
    JOB_GROUP         VARCHAR(190) NOT NULL,
    DESCRIPTION       VARCHAR(250) DEFAULT NULL,
    JOB_CLASS_NAME    VARCHAR(250) NOT NULL,
    IS_DURABLE        VARCHAR(1)   NOT NULL,
    IS_NONCONCURRENT  VARCHAR(1)   NOT NULL,
    IS_UPDATE_DATA    VARCHAR(1)   NOT NULL,
    REQUESTS_RECOVERY VARCHAR(1)   NOT NULL,
    JOB_DATA          BLOB,
    PRIMARY KEY (SCHED_NAME, JOB_NAME, JOB_GROUP),
    KEY IDX_QRTZ_J_REQ_RECOVERY (SCHED_NAME, REQUESTS_RECOVERY),
    KEY IDX_QRTZ_J_GRP (SCHED_NAME, JOB_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_TRIGGERS (
    SCHED_NAME     VARCHAR(120) NOT NULL,
    TRIGGER_NAME   VARCHAR(190) NOT NULL,
    TRIGGER_GROUP  VARCHAR(190) NOT NULL,
    JOB_NAME       VARCHAR(190) NOT NULL,
    JOB_GROUP      VARCHAR(190) NOT NULL,
    DESCRIPTION    VARCHAR(250) DEFAULT NULL,
    NEXT_FIRE_TIME BIGINT       DEFAULT NULL,
    PREV_FIRE_TIME BIGINT       DEFAULT NULL,
    PRIORITY       INT          DEFAULT NULL,
    TRIGGER_STATE  VARCHAR(16)  NOT NULL,
    TRIGGER_TYPE   VARCHAR(8)   NOT NULL,
    START_TIME     BIGINT       NOT NULL,
    END_TIME       BIGINT       DEFAULT NULL,
    CALENDAR_NAME  VARCHAR(190) DEFAULT NULL,
    MISFIRE_INSTR  SMALLINT     DEFAULT NULL,
    JOB_DATA       BLOB,
    PRIMARY KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP),
    KEY IDX_QRTZ_T_J (SCHED_NAME, JOB_NAME, JOB_GROUP),
    KEY IDX_QRTZ_T_JG (SCHED_NAME, JOB_GROUP),
    KEY IDX_QRTZ_T_C (SCHED_NAME, CALENDAR_NAME),
    KEY IDX_QRTZ_T_G (SCHED_NAME, TRIGGER_GROUP),
    KEY IDX_QRTZ_T_STATE (SCHED_NAME, TRIGGER_STATE),
    KEY IDX_QRTZ_T_N_STATE (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP, TRIGGER_STATE),
    KEY IDX_QRTZ_T_N_G_STATE (SCHED_NAME, TRIGGER_GROUP, TRIGGER_STATE),
    KEY IDX_QRTZ_T_NEXT_FIRE_TIME (SCHED_NAME, NEXT_FIRE_TIME),
    KEY IDX_QRTZ_T_NFT_ST (SCHED_NAME, TRIGGER_STATE, NEXT_FIRE_TIME),
    KEY IDX_QRTZ_T_NFT_MISFIRE (SCHED_NAME, MISFIRE_INSTR, NEXT_FIRE_TIME),
    KEY IDX_QRTZ_T_NFT_ST_MISFIRE (SCHED_NAME, MISFIRE_INSTR, NEXT_FIRE_TIME, TRIGGER_STATE),
    KEY IDX_QRTZ_T_NFT_ST_MISFIRE_GRP (SCHED_NAME, MISFIRE_INSTR, NEXT_FIRE_TIME, TRIGGER_GROUP, TRIGGER_STATE),
    CONSTRAINT FK_QRTZ_TRIGGERS_JOB_DETAILS FOREIGN KEY (SCHED_NAME, JOB_NAME, JOB_GROUP)
        REFERENCES QRTZ_JOB_DETAILS (SCHED_NAME, JOB_NAME, JOB_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_SIMPLE_TRIGGERS (
    SCHED_NAME      VARCHAR(120) NOT NULL,
    TRIGGER_NAME    VARCHAR(190) NOT NULL,
    TRIGGER_GROUP   VARCHAR(190) NOT NULL,
    REPEAT_COUNT    BIGINT       NOT NULL,
    REPEAT_INTERVAL BIGINT       NOT NULL,
    TIMES_TRIGGERED BIGINT       NOT NULL,
    PRIMARY KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP),
    CONSTRAINT FK_QRTZ_SIMPLE_TRIGGERS FOREIGN KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
        REFERENCES QRTZ_TRIGGERS (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_CRON_TRIGGERS (
    SCHED_NAME      VARCHAR(120) NOT NULL,
    TRIGGER_NAME    VARCHAR(190) NOT NULL,
    TRIGGER_GROUP   VARCHAR(190) NOT NULL,
    CRON_EXPRESSION VARCHAR(120) NOT NULL,
    TIME_ZONE_ID    VARCHAR(80) DEFAULT NULL,
    PRIMARY KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP),
    CONSTRAINT FK_QRTZ_CRON_TRIGGERS FOREIGN KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
        REFERENCES QRTZ_TRIGGERS (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_SIMPROP_TRIGGERS (
    SCHED_NAME    VARCHAR(120) NOT NULL,
    TRIGGER_NAME  VARCHAR(190) NOT NULL,
    TRIGGER_GROUP VARCHAR(190) NOT NULL,
    STR_PROP_1    VARCHAR(512) DEFAULT NULL,
    STR_PROP_2    VARCHAR(512) DEFAULT NULL,
    STR_PROP_3    VARCHAR(512) DEFAULT NULL,
    INT_PROP_1    INT          DEFAULT NULL,
    INT_PROP_2    INT          DEFAULT NULL,
    LONG_PROP_1   BIGINT       DEFAULT NULL,
    LONG_PROP_2   BIGINT       DEFAULT NULL,
    DEC_PROP_1    DECIMAL(13, 4) DEFAULT NULL,
    DEC_PROP_2    DECIMAL(13, 4) DEFAULT NULL,
    BOOL_PROP_1   VARCHAR(1)   DEFAULT NULL,
    BOOL_PROP_2   VARCHAR(1)   DEFAULT NULL,
    PRIMARY KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP),
    CONSTRAINT FK_QRTZ_SIMPROP_TRIGGERS FOREIGN KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
        REFERENCES QRTZ_TRIGGERS (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_BLOB_TRIGGERS (
    SCHED_NAME    VARCHAR(120) NOT NULL,
    TRIGGER_NAME  VARCHAR(190) NOT NULL,
    TRIGGER_GROUP VARCHAR(190) NOT NULL,
    BLOB_DATA     BLOB,
    PRIMARY KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP),
    CONSTRAINT FK_QRTZ_BLOB_TRIGGERS FOREIGN KEY (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
        REFERENCES QRTZ_TRIGGERS (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_CALENDARS (
    SCHED_NAME    VARCHAR(120) NOT NULL,
    CALENDAR_NAME VARCHAR(190) NOT NULL,
    CALENDAR      BLOB         NOT NULL,
    PRIMARY KEY (SCHED_NAME, CALENDAR_NAME)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_PAUSED_TRIGGER_GRPS (
    SCHED_NAME    VARCHAR(120) NOT NULL,
    TRIGGER_GROUP VARCHAR(190) NOT NULL,
    PRIMARY KEY (SCHED_NAME, TRIGGER_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_FIRED_TRIGGERS (
    SCHED_NAME        VARCHAR(120) NOT NULL,
    ENTRY_ID          VARCHAR(95)  NOT NULL,
    TRIGGER_NAME      VARCHAR(190) NOT NULL,
    TRIGGER_GROUP     VARCHAR(190) NOT NULL,
    INSTANCE_NAME     VARCHAR(190) NOT NULL,
    FIRED_TIME        BIGINT       NOT NULL,
    SCHED_TIME        BIGINT       NOT NULL,
    PRIORITY          INT          NOT NULL,
    STATE             VARCHAR(16)  NOT NULL,
    JOB_NAME          VARCHAR(190) DEFAULT NULL,
    JOB_GROUP         VARCHAR(190) DEFAULT NULL,
    IS_NONCONCURRENT  VARCHAR(1)   DEFAULT NULL,
    REQUESTS_RECOVERY VARCHAR(1)   DEFAULT NULL,
    PRIMARY KEY (SCHED_NAME, ENTRY_ID),
    KEY IDX_QRTZ_FT_TRIG_INST_NAME (SCHED_NAME, INSTANCE_NAME),
    KEY IDX_QRTZ_FT_INST_JOB_REQ_RCVRY (SCHED_NAME, INSTANCE_NAME, REQUESTS_RECOVERY),
    KEY IDX_QRTZ_FT_J_G (SCHED_NAME, JOB_NAME, JOB_GROUP),
    KEY IDX_QRTZ_FT_JG (SCHED_NAME, JOB_GROUP),
    KEY IDX_QRTZ_FT_T_G (SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP),
    KEY IDX_QRTZ_FT_TG (SCHED_NAME, TRIGGER_GROUP)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_SCHEDULER_STATE (
    SCHED_NAME        VARCHAR(120) NOT NULL,
    INSTANCE_NAME     VARCHAR(190) NOT NULL,
    LAST_CHECKIN_TIME BIGINT       NOT NULL,
    CHECKIN_INTERVAL  BIGINT       NOT NULL,
    PRIMARY KEY (SCHED_NAME, INSTANCE_NAME)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE QRTZ_LOCKS (
    SCHED_NAME VARCHAR(120) NOT NULL,
    LOCK_NAME  VARCHAR(40)  NOT NULL,
    PRIMARY KEY (SCHED_NAME, LOCK_NAME)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;