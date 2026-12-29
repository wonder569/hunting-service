ALTER TABLE t_task
    ADD COLUMN callback_blocked_status VARCHAR(16) NULL COMMENT '永久失败且等待人工重试的回调目标状态',
    ADD COLUMN callback_blocked_reason VARCHAR(255) NULL COMMENT '人工重试时使用的原回调说明',
    ADD COLUMN callback_refresh_pending BOOLEAN NOT NULL DEFAULT FALSE COMMENT '对账后需补报已回调的终态计数';

ALTER TABLE t_hunting_upload
    ADD COLUMN reconciliation_action VARCHAR(24) NULL COMMENT '最近一次人工对账决定',
    ADD COLUMN reconciled_by VARCHAR(255) NULL COMMENT '最近一次人工对账操作人',
    ADD COLUMN reconciled_at TIMESTAMP(6) NULL COMMENT '最近一次人工对账时间';
