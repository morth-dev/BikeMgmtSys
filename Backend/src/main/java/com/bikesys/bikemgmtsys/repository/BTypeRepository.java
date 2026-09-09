package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.BikeType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 车辆类型数据访问层
 * 继承 JpaRepository 获得 bike_type 表的基础 CRUD（save / findAll / deleteById 等）
 */
public interface BTypeRepository extends JpaRepository<BikeType, Long> {

    /**
     * 根据类型名称查询类型
     * 名称唯一，用于“新增/编辑车辆类型”时校验名称是否已被占用，
     * 也可用于按名称回查类型对象
     *
     * @param name 类型名称（如 山地车）
     * @return 匹配的类型（可能为空）
     */
    Optional<BikeType> findByName(String name);

    /**
     * 判断类型名称是否已存在
     * 返回 true 表示已存在；通常用于新增类型前的唯一性校验，
     * 相比 findByName 无需查出完整对象、性能更好
     *
     * @param name 类型名称
     * @return true=已存在，false=不存在
     */
    boolean existsByName(String name);
}
