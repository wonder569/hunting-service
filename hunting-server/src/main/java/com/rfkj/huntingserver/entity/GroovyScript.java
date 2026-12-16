package com.rfkj.huntingserver.entity;


import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Data
@AllArgsConstructor
@NoArgsConstructor
@Table(name = "t_groovy_script")
public class GroovyScript {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    // 标题
    private String title;

    // 描述
    @Column(length = 1000)
    private String description;

    // MD5 值
    private String md5;

    // 版本号
    private String version;

    // 是否激活
    private String activated;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String scriptContent;

}
