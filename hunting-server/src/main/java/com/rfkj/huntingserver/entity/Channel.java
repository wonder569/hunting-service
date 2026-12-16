package com.rfkj.huntingserver.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.NoArgsConstructor;


@Entity
@Data
@Table(name = "t_channel")
@AllArgsConstructor
@NoArgsConstructor
public class Channel {

    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    // 渠道名称
    private String channelName;

    // 渠道URL
    private String channelUrl;

    // 登录类型
    private String loginType;

    // 权重 数据库默认5
    private Integer weight;

    // 渠道描述
    private String channelDesc;

}
