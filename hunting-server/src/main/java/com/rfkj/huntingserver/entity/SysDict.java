package com.rfkj.huntingserver.entity;


import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Table(name = "t_sys_dict")
public class SysDict {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    private Integer pId;

    private String dictCode;

    private String dictName;

    private String dictValue;

    private String dictType;

    private String remark;

}
