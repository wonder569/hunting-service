package com.rfkj.huntingserver.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "t_account")
public class Account {
    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    // 账号
    private String accountNumber;
    // 账号密码
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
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

    public Account() {
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public void setAccountNumber(String accountNumber) {
        this.accountNumber = accountNumber;
    }

    public String getAccountPassword() {
        return accountPassword;
    }

    public void setAccountPassword(String accountPassword) {
        this.accountPassword = accountPassword;
    }

    public String getAccountUsername() {
        return accountUsername;
    }

    public void setAccountUsername(String accountUsername) {
        this.accountUsername = accountUsername;
    }

    public String getAccountDesc() {
        return accountDesc;
    }

    public void setAccountDesc(String accountDesc) {
        this.accountDesc = accountDesc;
    }

    public Integer getChatProps() {
        return chatProps;
    }

    public void setChatProps(Integer chatProps) {
        this.chatProps = chatProps;
    }

    public Integer getRelateChannel() {
        return relateChannel;
    }

    public void setRelateChannel(Integer relateChannel) {
        this.relateChannel = relateChannel;
    }

    public Integer getRelateEdgeNode() {
        return relateEdgeNode;
    }

    public void setRelateEdgeNode(Integer relateEdgeNode) {
        this.relateEdgeNode = relateEdgeNode;
    }
}
