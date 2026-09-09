package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.Bike;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 车辆数据访问层
 * 继承 JpaRepository 获得 bike 表的基础 CRUD（save / findAll / deleteById 等）
 */
public interface BikeRepository extends JpaRepository<Bike, Long> {

    /**
     * 根据车辆编号查询车辆
     * 车辆编号唯一（如 B20240001），结果至多一条；
     * 用于车辆录入查重、按编号精确查找等场景
     *
     * @param bikeNo 车辆编号
     * @return 匹配的车辆（可能为空）
     */
    Optional<Bike> findByBikeNo(String bikeNo);

    /**
     * 根据车辆状态查询车辆列表
     * 状态含义：0=空闲可租 1=已租出 2=维修中 3=已报废，
     * 用于按状态筛选车辆（如维修列表、可租车辆列表）
     *
     * @param status 车辆状态
     * @return 该状态下的全部车辆
     */
    List<Bike> findByStatus(Integer status);

    /**
     * 根据车辆类型ID查询车辆列表
     * 用于查看某类型下挂载的全部车辆；
     * 也可配合判断“该类型下是否仍有车辆”，作为删除类型前的校验
     *
     * @param typeId 车辆类型ID（关联 bike_type.id）
     * @return 该类型下的全部车辆
     */
    List<Bike> findByTypeId(Long typeId);

    /**
     * 统计指定状态的车辆数量
     * 用于工作台统计：如 status=0 即可租车辆数、status=2 为维修中数量
     *
     * @param status 车辆状态
     * @return 该状态下的车辆总数
     */
    long countByStatus(Integer status);

    /**
     * 判断车辆编号是否已存在
     * 返回 true 表示已存在；用于车辆入库前的编号唯一性校验，
     * 相比 findByBikeNo 无需查出完整对象、性能更好
     *
     * @param bikeNo 车辆编号
     * @return true=已存在，false=不存在
     */
    boolean existsByBikeNo(String bikeNo);
}
