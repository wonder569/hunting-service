package com.rfkj.huntingserver.dto;

/**
 * 匹配降级档位。命中 0 条才降级，实际使用的档位写回 {@code t_task.last_match_level} 便于排查。
 *
 * <ul>
 *   <li>{@link #L1} 全硬过滤：年龄/性别/技能/行业/学历/学校类型/工作性质/期望薪资/工作年限/期望岗位/求职状态；</li>
 *   <li>{@link #L2} 去掉行业与学校类型（渠道字段最常缺失、口径最不一致的两个维度）；</li>
 *   <li>{@link #L3} 只保留期望岗位交集与工作年限下限；</li>
 *   <li>{@link #L4} 只要有简历产物就算命中（用户确认的下限：宁可回不精准的，也不能不回）。</li>
 * </ul>
 *
 * <p>{@code location} 不参与任何档位的硬过滤：平台给的是「国际大厦」这类楼宇级地址，
 * 而画像里通常是城市/区级，粒度对不上，只作为打分项。</p>
 */
public enum MatchLevel {

    L1(1),
    L2(2),
    L3(3),
    L4(4);

    private final int rank;

    MatchLevel(int rank) {
        this.rank = rank;
    }

    /** 数值越大越宽松。 */
    public int rank() {
        return rank;
    }

    public String code() {
        return name();
    }

    public static MatchLevel fromCode(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        for (MatchLevel level : values()) {
            if (level.name().equals(normalized)) {
                return level;
            }
        }
        return null;
    }

    public static boolean isSupported(String value) {
        return fromCode(value) != null;
    }

    /** 从当前档位往下降一级；已经是最低档时返回自身。 */
    public MatchLevel next() {
        return rank >= L4.rank ? L4 : values()[rank];
    }
}
