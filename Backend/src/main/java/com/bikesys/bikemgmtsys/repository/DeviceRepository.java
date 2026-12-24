package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.Device;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

/**
 * 设备台账数据访问层
 * <p>
 * - 继承 JpaRepository：获得 device 表的基础 CRUD
 * - 继承 JpaSpecificationExecutor：支撑设备列表的「多条件组合 + 动态拼接」查询
 *   （编号/在线状态/启用状态/绑定车辆 任意组合），与项目其他仓库的约定一致
 */
public interface DeviceRepository extends JpaRepository<Device, Long>, JpaSpecificationExecutor<Device> {

    /**
     * 按设备编号查询设备
     * 设备编号唯一（且是 MQTT 用户名），结果至多一条。
     * <p>
     * 这是上报流水线的<b>入口查询</b>：收到报文先取 deviceNo，用它查出设备，
     * 查不到则直接丢弃（未登记的设备不允许写入任何数据）。
     *
     * @param deviceNo 设备编号
     * @return 匹配的设备（可能为空）
     */
    Optional<Device> findByDeviceNo(String deviceNo);

    /**
     * 按绑定的车辆ID查询设备
     * 用于「这辆车装了哪个设备」以及解绑前的反向查询。
     * 由于 device.bike_id 有唯一约束，结果至多一条。
     *
     * @param bikeId 车辆ID
     * @return 匹配的设备（可能为空）
     */
    Optional<Device> findByBikeId(Long bikeId);

    /**
     * 按设备编号模糊查询（列表页关键词搜索用）
     * 采用数据库侧 LIKE，避免把整张设备表拉到内存过滤 ——
     * 这与项目中 {@code BikeRepository.findByBikeNoContaining} 的处理方式一致。
     *
     * @param deviceNo 编号关键词
     * @return 匹配的设备列表
     */
    List<Device> findByDeviceNoContaining(String deviceNo);

    /**
     * 判断设备编号是否已存在
     * 用于新增设备前的唯一性校验，比 findByDeviceNo 更轻量
     *
     * @param deviceNo 设备编号
     * @return true=已存在
     */
    boolean existsByDeviceNo(String deviceNo);

    /**
     * 判断该车辆是否已被其他设备绑定（排除指定设备自身）
     * <p>
     * 用途：绑定车辆时校验。数据库层的 uk_device_bike 唯一约束会兜底，
     * 但把校验提前到 Service 能做<b>友好报错</b>（唯一约束冲突只会抛
     * DataIntegrityViolationException，用户看到的是 SQL 报错）。
     * 排除自身是为了「把设备重新绑到它已经绑着的同一辆车」时不被误判为冲突。
     *
     * @param bikeId 车辆ID
     * @param id     要排除的设备ID（通常是当前正在编辑的设备）
     * @return true=已被其他设备绑定
     */
    boolean existsByBikeIdAndIdNot(Long bikeId, Long id);

    /**
     * 统计指定在线状态的设备数量
     * 用于设备总览统计（在线数/离线数），也用于车辆列表页的整体在线率展示
     *
     * @param online 在线状态：0=离线 1=在线
     * @return 设备数量
     */
    long countByOnline(Integer online);

    /**
     * 按在线状态查询设备列表
     * 用于离线设备巡检（找出所有已离线设备以便运维跟进）
     *
     * @param online 在线状态：0=离线 1=在线
     * @return 设备列表
     */
    List<Device> findByOnline(Integer online);

    /**
     * 统计绑定了设备的车辆数（即「已装设备」的车辆数量）
     * 用于计算车队设备覆盖率。注意 bike_id 为 NULL 的设备不计入。
     *
     * @return 已绑定设备的数量
     */
    long countByBikeIdNotNull();
}
