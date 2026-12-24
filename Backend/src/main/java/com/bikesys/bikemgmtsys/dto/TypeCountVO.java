package com.bikesys.bikemgmtsys.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 按车辆类型统计视图对象
 * <p>
 * 对应 bike.sql 中预留的统计 SQL：
 * SELECT t.name, COUNT(b.id) FROM bike_type t LEFT JOIN bike b ON b.type_id = t.id GROUP BY ...
 * <p>
 * 单独建 VO 而不是把「类型 + 计数」塞回 BikeType 实体：
 * 计数不是 bike_type 表的字段，混入实体会让实体与表结构不一致，
 * 也会在 JPA 保存实体时产生无意义的列。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TypeCountVO {

    /** 类型ID（关联 bike_type.id） */
    private Long typeId;

    /** 类型名称（如 山地车/公路车） */
    private String typeName;

    /** 该类型下的车辆数量（无车辆的类型的计为 0） */
    private long total;
}
