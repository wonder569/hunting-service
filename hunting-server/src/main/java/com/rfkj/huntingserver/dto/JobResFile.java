package com.rfkj.huntingserver.dto;


import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class JobResFile {

    private String source;
    private String externalId;
    private String name;
    private String sourceUrl;
    private byte[] file;
}
