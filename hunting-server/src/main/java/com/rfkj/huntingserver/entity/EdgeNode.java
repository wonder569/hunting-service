package com.rfkj.huntingserver.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import java.util.Date;

@Entity
@Table(name = "t_edge_node")
@Getter
@Setter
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
}
