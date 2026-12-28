ALTER TABLE t_groovy_script
    ADD COLUMN script_group VARCHAR(16) NOT NULL DEFAULT '其他' COMMENT '工具脚本分组';
