package com.rfkj.huntingserver.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Date;

@Entity
@Table(name = "t_edge_node")
public class EdgeNode {
    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    // 节点名称
    private String nodeName;
    // 节点URL
    private String nodeUrl;

    private String endpoint;
    // 节点 MCP 端点的 API Key：由服务端保存，下发节点调用时放入 X-API-Key 请求头。
    // 写入只在新增/编辑节点时进行，接口响应中不回传。
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Column(name = "api_key", length = 255)
    private String apiKey;
    // 节点最后使用时间
    private Date lastActiveTime;

    public EdgeNode() {
    }

    public Integer getId() {
        return this.id;
    }

    public String getEndpoint(){
        return this.endpoint;
    }

    public String getNodeName() {
        return this.nodeName;
    }

    public String getNodeUrl() {
        return this.nodeUrl;
    }

    public String getApiKey() {
        return this.apiKey;
    }

    public Date getLastActiveTime() {
        return this.lastActiveTime;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public void setNodeName(String nodeName) {
        this.nodeName = nodeName;
    }

    public void setNodeUrl(String nodeUrl) {
        this.nodeUrl = nodeUrl;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public void setLastActiveTime(Date lastActiveTime) {
        this.lastActiveTime = lastActiveTime;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof EdgeNode)) return false;
        EdgeNode other = (EdgeNode) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$nodeName = this.getNodeName();
        Object other$nodeName = other.getNodeName();
        if (this$nodeName == null ? other$nodeName != null : !this$nodeName.equals(other$nodeName)) return false;
        Object this$nodeUrl = this.getNodeUrl();
        Object other$nodeUrl = other.getNodeUrl();
        if (this$nodeUrl == null ? other$nodeUrl != null : !this$nodeUrl.equals(other$nodeUrl)) return false;
        Object this$apiKey = this.getApiKey();
        Object other$apiKey = other.getApiKey();
        if (this$apiKey == null ? other$apiKey != null : !this$apiKey.equals(other$apiKey)) return false;
        Object this$lastActiveTime = this.getLastActiveTime();
        Object other$lastActiveTime = other.getLastActiveTime();
        if (this$lastActiveTime == null ? other$lastActiveTime != null : !this$lastActiveTime.equals(other$lastActiveTime)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof EdgeNode;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $nodeName = this.getNodeName();
        result = result * PRIME + ($nodeName == null ? 43 : $nodeName.hashCode());
        Object $nodeUrl = this.getNodeUrl();
        result = result * PRIME + ($nodeUrl == null ? 43 : $nodeUrl.hashCode());
        Object $apiKey = this.getApiKey();
        result = result * PRIME + ($apiKey == null ? 43 : $apiKey.hashCode());
        Object $lastActiveTime = this.getLastActiveTime();
        result = result * PRIME + ($lastActiveTime == null ? 43 : $lastActiveTime.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "EdgeNode(id=" + this.getId() + ", nodeName=" + this.getNodeName() + ", nodeUrl=" + this.getNodeUrl() + ", apiKey=" + this.getApiKey() + ", lastActiveTime=" + this.getLastActiveTime() + ")";
    }
}
