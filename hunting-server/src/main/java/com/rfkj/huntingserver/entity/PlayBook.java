package com.rfkj.huntingserver.entity;

import lombok.Data;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Data
@Entity
@Table(name = "t_play_book")
public class PlayBook {
    
    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    // 剧本标题
    private String title;

    // 剧本描述
    private String description;

    // 剧本详情
    private String detail;

    // 关联渠道
    private Integer relateChannel;
}
