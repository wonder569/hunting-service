package com.rfkj.huntingserver.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.Date;

@Data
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

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    // 节点Token
    private String nodeToken;

    // 节点最后使用时间
    private Date lastActiveTime;
}
