package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * 车辆类型实体类
 * 对应数据库表 bike_type，字段与 bike.sql 建表脚本一一对应
 * （bike 表的 type_id 外键即关联本表 id）
 */
@Entity
@Table(name = "bike_type")
@Data
public class BikeType {

    /**
     * 类型ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 类型名称（如 山地车/公路车/共享单车）
     * 非空、唯一
     */
    @Column(name = "name", nullable = false, unique = true)
    private String name;

    /**
     * 备注（可记录该类型的用途、适用场景等）
     */
    @Column(name = "remark")
    private String remark;
}
