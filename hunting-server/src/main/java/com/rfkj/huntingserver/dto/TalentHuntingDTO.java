package com.rfkj.huntingserver.dto;

import lombok.Data;

import java.util.List;

import lombok.Builder;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import java.io.Serializable;

/**
 * 人才猎聘请求事件 DTO
 * 对应顶层 JSON 对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TalentHuntingDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 来源系统标识
     * 示例: "agent-platform"
     */
    private String source;

    /**
     * 负载数据，包含具体的招聘需求详情
     */
    private Payload payload;

    /**
     * 版本号
     * 示例: 1
     */
    private Integer version;

    /**
     * 事件唯一标识 ID
     * 示例: "91700a46-7c64-4246-bc29-29c022cb388e"
     */
    private String eventId;

    /**
     * 事件类型
     * 示例: "talent.hunting.requested"
     */
    private String eventType;

    /**
     * 事件发生时间 (ISO 8601 格式)
     * 示例: "2026-10-23T05:48:48.060101Z"
     * 建议在实际业务中转换为 java.time.Instant 或 java.util.Date
     */
    private String occurredAt;

    /**
     * 负载数据内部类
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Payload implements Serializable {

        private static final long serialVersionUID = 1L;

        /**
         * 职位需求 ID
         * 示例: "d5cf0627-c131-4b39-a9cb-931522f19810"
         */
        private String jdId;

        /**
         * 任务 ID
         * 示例: "bd40c301-b5b0-4bd4-9670-83da25dc044b"
         */
        private String taskId;

        /**
         * 所有者 ID (可能是发布者或HR ID)
         * 示例: "9107c863-e960-4ea2-be90-0fa85a202913"
         */
        private String ownerId;

        /**
         * 猎聘条件/岗位要求详情
         */
        private HuntingCondition huntingCondition;
    }

    /**
     * 猎聘条件/岗位要求内部类
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HuntingCondition implements Serializable {

        private static final long serialVersionUID = 1L;

        /**
         * 最大年龄限制 (null 表示无限制)
         */
        private Integer ageMax;

        /**
         * 最小年龄限制 (null 表示无限制)
         */
        private Integer ageMin;

        /**
         * 性别要求 (null 表示无限制)
         */
        private String gender;

        /**
         * 技能要求列表
         * 示例: ["Python", "FastAPI", "MySQL", "Redis", "Docker", "REST API设计", "自动化测试", "性能问题排查"]
         */
        private List<String> skills;

        /**
         * 行业要求列表 (空列表表示无特定限制)
         */
        private List<String> industry;

        /**
         * 工作地点要求列表 (空列表表示无特定限制)
         */
        private List<String> location;

        /**
         * 元数据信息，包含额外的描述和时间信息
         */
        private MetaData metaData;

        /**
         * 学历要求列表
         * 示例: ["本科及以上"]
         */
        private List<String> education;

        /**
         * 工作性质列表 (空列表表示无特定限制，如全职/兼职)
         */
        private List<String> jobNature;

        /**
         * 最高薪资 (null 表示面议或未指定)
         */
        private Double salaryMax;

        /**
         * 最低薪资 (null 表示面议或未指定)
         */
        private Double salaryMin;

        /**
         * 具体工作内容/职责列表
         * 示例: ["订单服务开发", "数据接口开发", "团队协作", "编写清晰的技术文档"]
         */
        private List<String> engageWork;

        /**
         * 学校类型要求列表 (空列表表示无特定限制，如985/211)
         */
        private List<String> schoolType;

        /**
         * 最大工作年限 (null 表示无上限)
         */
        private Integer workYearMax;

        /**
         * 最小工作年限
         * 示例: 3
         */
        private Integer workYearMin;

        /**
         * 期望招聘职位名称列表
         * 示例: ["Python后端工程师"]
         */
        private List<String> expectedWork;

        /**
         * 求职状态列表 (空列表表示不限制)
         */
        private List<String> jobSearchStatus;
    }

    /**
     * 元数据内部类
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MetaData implements Serializable {

        private static final long serialVersionUID = 1L;

        /**
         * 追踪 ID，用于链路追踪
         * 示例: "d5cf0627-c131-4b39-a9cb-931522f19810"
         */
        private String traceId;

        /**
         * 任务结束时间 (null 表示长期有效或未设定)
         */
        private String taskEndTime;

        /**
         * 详细的需求描述文本
         * 示例: "这是接口联调的虚构岗位。招聘 Python 后端工程师..."
         */
        private String requirements;

        /**
         * 任务开始时间
         * 示例: "2026-10-23"
         */
        private String taskStartTime;

        /**
         * 最大招聘人数
         * 示例: 10
         */
        private Integer recruitmentMax;
    }
}
