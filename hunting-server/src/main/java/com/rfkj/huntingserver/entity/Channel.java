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

    public Integer getId() {
        return this.id;
    }

    public String getChannelName() {
        return this.channelName;
    }

    public String getChannelUrl() {
        return this.channelUrl;
    }

    public String getLoginType() {
        return this.loginType;
    }

    public Integer getWeight() {
        return this.weight;
    }

    public String getChannelDesc() {
        return this.channelDesc;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setChannelName(String channelName) {
        this.channelName = channelName;
    }

    public void setChannelUrl(String channelUrl) {
        this.channelUrl = channelUrl;
    }

    public void setLoginType(String loginType) {
        this.loginType = loginType;
    }

    public void setWeight(Integer weight) {
        this.weight = weight;
    }

    public void setChannelDesc(String channelDesc) {
        this.channelDesc = channelDesc;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof Channel)) return false;
        Channel other = (Channel) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$weight = this.getWeight();
        Object other$weight = other.getWeight();
        if (this$weight == null ? other$weight != null : !this$weight.equals(other$weight)) return false;
        Object this$channelName = this.getChannelName();
        Object other$channelName = other.getChannelName();
        if (this$channelName == null ? other$channelName != null : !this$channelName.equals(other$channelName)) return false;
        Object this$channelUrl = this.getChannelUrl();
        Object other$channelUrl = other.getChannelUrl();
        if (this$channelUrl == null ? other$channelUrl != null : !this$channelUrl.equals(other$channelUrl)) return false;
        Object this$loginType = this.getLoginType();
        Object other$loginType = other.getLoginType();
        if (this$loginType == null ? other$loginType != null : !this$loginType.equals(other$loginType)) return false;
        Object this$channelDesc = this.getChannelDesc();
        Object other$channelDesc = other.getChannelDesc();
        if (this$channelDesc == null ? other$channelDesc != null : !this$channelDesc.equals(other$channelDesc)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof Channel;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $weight = this.getWeight();
        result = result * PRIME + ($weight == null ? 43 : $weight.hashCode());
        Object $channelName = this.getChannelName();
        result = result * PRIME + ($channelName == null ? 43 : $channelName.hashCode());
        Object $channelUrl = this.getChannelUrl();
        result = result * PRIME + ($channelUrl == null ? 43 : $channelUrl.hashCode());
        Object $loginType = this.getLoginType();
        result = result * PRIME + ($loginType == null ? 43 : $loginType.hashCode());
        Object $channelDesc = this.getChannelDesc();
        result = result * PRIME + ($channelDesc == null ? 43 : $channelDesc.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "Channel(id=" + this.getId() + ", channelName=" + this.getChannelName() + ", channelUrl=" + this.getChannelUrl() + ", loginType=" + this.getLoginType() + ", weight=" + this.getWeight() + ", channelDesc=" + this.getChannelDesc() + ")";
    }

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
}
