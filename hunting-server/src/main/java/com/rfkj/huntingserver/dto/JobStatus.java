package com.rfkj.huntingserver.dto;


import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class JobStatus {

    private String status;
    private Progress progress;
    private String reason;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Progress {
        private Integer targetCount;
        private Integer foundCount;
        private Integer uploadedCount;
    }
}
