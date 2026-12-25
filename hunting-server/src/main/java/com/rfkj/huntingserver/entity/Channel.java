package com.rfkj.huntingserver.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "t_channel")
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

    public Channel(Integer id, String channelName, String channelUrl, String loginType, Integer weight, String channelDesc) {
        this.id = id;
        this.channelName = channelName;
        this.channelUrl = channelUrl;
        this.loginType = loginType;
        this.weight = weight;
        this.channelDesc = channelDesc;
    }

    public Channel() {
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getChannelName() {
        return channelName;
    }

    public void setChannelName(String channelName) {
        this.channelName = channelName;
    }

    public String getChannelUrl() {
        return channelUrl;
    }

    public void setChannelUrl(String channelUrl) {
        this.channelUrl = channelUrl;
    }

    public String getLoginType() {
        return loginType;
    }

    public void setLoginType(String loginType) {
        this.loginType = loginType;
    }

    public Integer getWeight() {
        return weight;
    }

    public void setWeight(Integer weight) {
        this.weight = weight;
    }

    public String getChannelDesc() {
        return channelDesc;
    }

    public void setChannelDesc(String channelDesc) {
        this.channelDesc = channelDesc;
    }
}
