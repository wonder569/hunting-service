package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;

/**
 * 候选人画像的数组型维度标签（skills / industries / expectedJobs / jobNature / education /
 * schoolType / location）。
 *
 * <p>用子表而不是 JSON 函数：匹配时可以走 {@code (dim, tag_value)} 索引做 EXISTS 半连接，
 * 也能反查「某个技能/行业下有哪些候选人」。</p>
 */
@Entity
@Table(name = "t_candidate_profile_tag", indexes = {
        @Index(name = "idx_profile_tag_lookup", columnList = "dim,tag_value")
})
@IdClass(CandidateProfileTag.Key.class)
public class CandidateProfileTag {

    /** 维度名常量：与 {@code hunting_condition} 的数组字段一一对应。 */
    public static final String DIM_SKILLS = "skills";
    public static final String DIM_INDUSTRIES = "industries";
    public static final String DIM_EXPECTED_JOBS = "expectedJobs";
    public static final String DIM_JOB_NATURE = "jobNature";
    public static final String DIM_EDUCATION = "education";
    public static final String DIM_SCHOOL_TYPE = "schoolType";
    public static final String DIM_LOCATION = "location";
    public static final String DIM_JOB_SEARCH_STATUS = "jobSearchStatus";

    @Id
    @Column(name = "candidate_id", nullable = false)
    private Integer candidateId;

    @Id
    @Column(name = "dim", length = 32, nullable = false)
    private String dim;

    @Id
    @Column(name = "tag_value", length = 128, nullable = false)
    private String tagValue;

    public CandidateProfileTag() {
    }

    public CandidateProfileTag(Integer candidateId, String dim, String tagValue) {
        this.candidateId = candidateId;
        this.dim = dim;
        this.tagValue = tagValue;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public void setCandidateId(Integer candidateId) {
        this.candidateId = candidateId;
    }

    public String getDim() {
        return dim;
    }

    public void setDim(String dim) {
        this.dim = dim;
    }

    public String getTagValue() {
        return tagValue;
    }

    public void setTagValue(String tagValue) {
        this.tagValue = tagValue;
    }

    /** 复合主键：candidate_id + dim + tag_value。 */
    public static class Key implements Serializable {

        private Integer candidateId;
        private String dim;
        private String tagValue;

        public Key() {
        }

        public Key(Integer candidateId, String dim, String tagValue) {
            this.candidateId = candidateId;
            this.dim = dim;
            this.tagValue = tagValue;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Key other)) {
                return false;
            }
            return Objects.equals(candidateId, other.candidateId)
                    && Objects.equals(dim, other.dim)
                    && Objects.equals(tagValue, other.tagValue);
        }

        @Override
        public int hashCode() {
            return Objects.hash(candidateId, dim, tagValue);
        }
    }
}
