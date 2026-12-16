package com.rfkj.huntingserver.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "t_account")
@Data
public class Account {

    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    // 账号
    private String accountNumber;

    // 账号密码
    @JsonProperty (access = JsonProperty.Access.WRITE_ONLY)
    private String accountPassword;

    // 账号持有人
    private String accountUsername;

    // 账号描述
    private String accountDesc;

    // 聊天道具数量
    private Integer chatProps;

    // 关联的渠道
    private Integer relateChannel;

    // 关联的节点
    @Column(name = "relate_edge_node")
    private Integer relateEdgeNode;

}
