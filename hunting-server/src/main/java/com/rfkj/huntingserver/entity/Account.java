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
        return this.id;
    }

    public String getAccountNumber() {
        return this.accountNumber;
    }

    public String getAccountPassword() {
        return this.accountPassword;
    }

    public String getAccountUsername() {
        return this.accountUsername;
    }

    public String getAccountDesc() {
        return this.accountDesc;
    }

    public Integer getChatProps() {
        return this.chatProps;
    }

    public Integer getRelateChannel() {
        return this.relateChannel;
    }

    public Integer getRelateEdgeNode() {
        return this.relateEdgeNode;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setAccountNumber(String accountNumber) {
        this.accountNumber = accountNumber;
    }

    public void setAccountPassword(String accountPassword) {
        this.accountPassword = accountPassword;
    }

    public void setAccountUsername(String accountUsername) {
        this.accountUsername = accountUsername;
    }

    public void setAccountDesc(String accountDesc) {
        this.accountDesc = accountDesc;
    }

    public void setChatProps(Integer chatProps) {
        this.chatProps = chatProps;
    }

    public void setRelateChannel(Integer relateChannel) {
        this.relateChannel = relateChannel;
    }

    public void setRelateEdgeNode(Integer relateEdgeNode) {
        this.relateEdgeNode = relateEdgeNode;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof Account)) return false;
        Account other = (Account) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$chatProps = this.getChatProps();
        Object other$chatProps = other.getChatProps();
        if (this$chatProps == null ? other$chatProps != null : !this$chatProps.equals(other$chatProps)) return false;
        Object this$relateChannel = this.getRelateChannel();
        Object other$relateChannel = other.getRelateChannel();
        if (this$relateChannel == null ? other$relateChannel != null : !this$relateChannel.equals(other$relateChannel)) return false;
        Object this$relateEdgeNode = this.getRelateEdgeNode();
        Object other$relateEdgeNode = other.getRelateEdgeNode();
        if (this$relateEdgeNode == null ? other$relateEdgeNode != null : !this$relateEdgeNode.equals(other$relateEdgeNode)) return false;
        Object this$accountNumber = this.getAccountNumber();
        Object other$accountNumber = other.getAccountNumber();
        if (this$accountNumber == null ? other$accountNumber != null : !this$accountNumber.equals(other$accountNumber)) return false;
        Object this$accountPassword = this.getAccountPassword();
        Object other$accountPassword = other.getAccountPassword();
        if (this$accountPassword == null ? other$accountPassword != null : !this$accountPassword.equals(other$accountPassword)) return false;
        Object this$accountUsername = this.getAccountUsername();
        Object other$accountUsername = other.getAccountUsername();
        if (this$accountUsername == null ? other$accountUsername != null : !this$accountUsername.equals(other$accountUsername)) return false;
        Object this$accountDesc = this.getAccountDesc();
        Object other$accountDesc = other.getAccountDesc();
        if (this$accountDesc == null ? other$accountDesc != null : !this$accountDesc.equals(other$accountDesc)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof Account;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $chatProps = this.getChatProps();
        result = result * PRIME + ($chatProps == null ? 43 : $chatProps.hashCode());
        Object $relateChannel = this.getRelateChannel();
        result = result * PRIME + ($relateChannel == null ? 43 : $relateChannel.hashCode());
        Object $relateEdgeNode = this.getRelateEdgeNode();
        result = result * PRIME + ($relateEdgeNode == null ? 43 : $relateEdgeNode.hashCode());
        Object $accountNumber = this.getAccountNumber();
        result = result * PRIME + ($accountNumber == null ? 43 : $accountNumber.hashCode());
        Object $accountPassword = this.getAccountPassword();
        result = result * PRIME + ($accountPassword == null ? 43 : $accountPassword.hashCode());
        Object $accountUsername = this.getAccountUsername();
        result = result * PRIME + ($accountUsername == null ? 43 : $accountUsername.hashCode());
        Object $accountDesc = this.getAccountDesc();
        result = result * PRIME + ($accountDesc == null ? 43 : $accountDesc.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "Account(id=" + this.getId() + ", accountNumber=" + this.getAccountNumber() + ", accountPassword=" + this.getAccountPassword() + ", accountUsername=" + this.getAccountUsername() + ", accountDesc=" + this.getAccountDesc() + ", chatProps=" + this.getChatProps() + ", relateChannel=" + this.getRelateChannel() + ", relateEdgeNode=" + this.getRelateEdgeNode() + ")";
    }
}
