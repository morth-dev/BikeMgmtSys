package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 自行车信息实体类
 * 对应数据库表 bike，字段与 bike.sql 建表脚本一一对应
 */
@Entity
@Table(name = "bike")
@Data
public class Bike {

    /**
     * 车辆ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 车辆编号
     * 非空、唯一
     */
    @Column(name = "bike_no", nullable = false, unique = true)
    private String bikeNo;

    /**
     * 车辆类型ID
     * 非空，关联 bike_type 表 id（此处仅存外键值，不做关联对象）
     */
    @Column(name = "type_id", nullable = false)
    private Long typeId;

    /**
     * 品牌
     */
    @Column(name = "brand")
    private String brand;

    /**
     * 车辆状态
     * 0=空闲可租 1=已租出 2=维修中 3=已报废
     */
    @Column(name = "status", nullable = false)
    private Integer status = 0;

    /**
     * 当前停放位置
     */
    @Column(name = "location")
    private String location;

    /**
     * 入库/购买日期
     */
    @Column(name = "purchase_date")
    private LocalDate purchaseDate;

    /**
     * 备注
     */
    @Column(name = "remark")
    private String remark;

    /**
     * 创建时间
     * 由数据库默认值 CURRENT_TIMESTAMP 自动生成，插入时无需赋值
     */
    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     * 由数据库 ON UPDATE CURRENT_TIMESTAMP 自动维护，无需手动赋值
     */
    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;
}
