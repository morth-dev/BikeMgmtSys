package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.Bike;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 车辆数据访问层
 * <p>
 * - 继承 JpaRepository：获得 bike 表的基础 CRUD（save / findAll / deleteById 等）
 * - 继承 JpaSpecificationExecutor：支撑车辆列表的“多条件组合 + 动态拼接”查询
 *   （编号/类型/状态/品牌 任意组合，条件为空则该条件不参与 SQL）
 */
public interface BikeRepository extends JpaRepository<Bike, Long>, JpaSpecificationExecutor<Bike> {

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
     * 查询已上报坐标的车辆（地图查看页打点数据源）
     * <p>
     * 只有 lat 与 lng 都非空的车辆才能在地图上落点：只上报纬度或只上报经度
     * 属于半截脏数据，落到地图上会把车辆画到错误位置（甚至几内亚湾）。
     * 存量车辆未装设备时两列为 NULL，自然被排除。
     *
     * @return 带完整经纬度的车辆列表，按 id 倒序（新车在前）
     */
    List<Bike> findByLatIsNotNullAndLngIsNotNullOrderByIdDesc();

    /**
     * 查询指定状态之外的全部车辆（利用率分母用）
     * <p>
     * 车辆利用率需要「未报废」车辆各自的入库日期，
     * 用 status <> 3 一次查出，避免逐个状态查再拼起来。
     *
     * @param status 要排除的状态（利用率传 3 已报废）
     * @return 非该状态的车辆列表
     */
    List<Bike> findByStatusNot(Integer status);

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
     * 按车辆编号模糊查询车辆（跨表过滤用）
     * <p>
     * 租借与维修列表都支持「按车辆编号搜索」，但编号在 bike 表上。
     * 早期实现是 findAll() 把整张车表拉到内存再过滤，车队规模上去后
     * 每次翻页都全表加载。改为数据库侧 LIKE，只回传命中的 ID 集合。
     *
     * @param bikeNo 编号关键词
     * @return 匹配的车辆列表
     */
    List<Bike> findByBikeNoContaining(String bikeNo);

    /**
     * 判断车辆编号是否已存在
     * 返回 true 表示已存在；用于车辆入库前的编号唯一性校验，
     * 相比 findByBikeNo 无需查出完整对象、性能更好
     *
     * @param bikeNo 车辆编号
     * @return true=已存在，false=不存在
     */
    boolean existsByBikeNo(String bikeNo);

    /**
     * 统计指定类型下的车辆数量
     * 用于“按类型统计车辆数”以及删除类型前的引用校验
     *
     * @param typeId 车辆类型ID（关联 bike_type.id）
     * @return 该类型下的车辆总数
     */
    long countByTypeId(Long typeId);

    /**
     * 按类型分组统计车辆数（只返回「有车的类型」）
     * <p>
     * 一次聚合查询拿到全部分组的计数，配合 bTypeRepository.findAll()
     * 在内存里合并，即可把「无车的类型」补成 0，
     * 避免逐个类型调用 countByTypeId 造成 N+1 查询。
     *
     * @return 每行为 [typeId, 车辆数] 的二维结果
     */
    @Query("select b.typeId, count(b) from Bike b group by b.typeId")
    List<Object[]> countGroupByTypeId();

    // ==================================================================
    // 物联网（IoT）遥测写入
    // ==================================================================

    /**
     * 【高频写入】更新车辆的遥测字段（电量/位置/心跳），并把在线状态置为 1
     * <p>
     * <b>为什么用批量 UPDATE 而不是加载实体后 save()</b>：
     * <ol>
     *   <li>电量/位置是高频字段（5 台车 30 秒间隔即约 1.4 万次/天），
     *       每次加载完整实体代价过高；</li>
     *   <li>实体 save() 会递增 {@code @Version}，与「租借/维修」的状态流转共用同一个
     *       版本号，会造成大量无谓的乐观锁冲突 —— 设备上报把版本号推高，
     *       前台改状态就会莫名报「请刷新后重试」。</li>
     * </ol>
     * <p>
     * <b>⭐ 为什么这样不破坏乐观锁（已查证 Hibernate 官方文档）</b>：
     * HQL/JPQL 批量 UPDATE <b>不会</b>自动递增 {@code @Version} 列（要让 Hibernate 递增
     * 须用 HQL 私有语法 {@code update versioned}，官方明确不建议手工干预版本号）。
     * 这不构成风险，因为 {@code @Version} 要保护的是「读到的 {@code status} 是否仍有效」，
     * 而本语句只触碰 {@code battery/lat/lng/last_online_at/iot_online} ——
     * 与 {@code status} 的<b>列集完全不相交</b>，因此状态读-判-写窗口的乐观锁保证完好无损。
     * <p>
     * <b>⚠️ 绝不允许把 status 加进本语句</b>：那等于绕过状态机与乐观锁，
     * 会让「维修中」的车被设备上报改成「空闲可租」，也会让重复上报造成重复结算。
     * 状态变更必须一律走 {@code BikeService.changeStatus}（本项目状态流转唯一入口）。
     * <p>
     * <b>⭐ 用 COALESCE 而非直接赋值的原因（这是一个实测出来的坑）</b>：
     * 本方法对<b>遥测与事件两类报文都会调用</b>（方案 §4 步骤⑥对两者都执行），
     * 但事件报文根本不含 battery/lat/lng。若直接 {@code set b.battery = :battery}，
     * 一条关锁事件就会把刚上报的电量与位置抹成 NULL，车辆列表上表现为
     * 「位置莫名消失」。用 COALESCE 表达「本次未上报就不覆盖」的语义：
     * 参数为 NULL 时保留原值。
     * <p>
     * 注意 {@code iotOnline} 与 {@code lastOnlineAt} <b>不</b>用 COALESCE：
     * 收到任何合法上报都意味着「设备此刻在线」，这两项必须无条件更新（心跳语义）。
     * <p>
     * {@code clearAutomatically = true}：批量更新绕过持久化上下文，
     * 若同一事务内之前加载过该 Bike 实体，缓存里会残留旧值，导致后续读取到已过时的数据。
     *
     * @param id      车辆ID
     * @param battery 电量百分比（可空：为空则保留原值）
     * @param lat     纬度（可空：为空则保留原值）
     * @param lng     经度（可空：为空则保留原值）
     * @param at      服务端接收时间
     * @return 受影响行数（0 表示车辆不存在）
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Bike b "
            + "set b.battery = coalesce(:battery, b.battery), "
            + "    b.lat = coalesce(:lat, b.lat), "
            + "    b.lng = coalesce(:lng, b.lng), "
            + "    b.lastOnlineAt = :at, b.iotOnline = 1 "
            + "where b.id = :id")
    int updateTelemetry(@Param("id") Long id,
                        @Param("battery") Integer battery,
                        @Param("lat") BigDecimal lat,
                        @Param("lng") BigDecimal lng,
                        @Param("at") LocalDateTime at);

    /**
     * 更新车辆的设备在线标记（离线巡检用）
     * <p>
     * 只改 {@code iot_online} 一列，同样<b>不碰 status</b>。
     * <p>
     * <b>⚠️ 离线绝不等于空闲可租</b>：本方法只改在线标记，
     * 不影响车辆能否被租出 —— 否则一辆被骑走却断网的车会被重复租出。
     *「是否禁止离线车租借」由独立开关 {@code iot.offline.block.rent} 控制。
     *
     * @param id     车辆ID
     * @param online 在线状态：0=离线 1=在线
     * @return 受影响行数
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Bike b set b.iotOnline = :online where b.id = :id")
    int updateIotOnline(@Param("id") Long id, @Param("online") Integer online);

    /**
     * 【绑定/解绑专用】更新车辆上的设备镜像字段
     * <p>
     * <b>为什么用批量 UPDATE 而不是加载实体后 save()</b>：
     * 绑定关系是 {@code device.bike_id} 的镜像（权威在那一边，见 {@link Bike#getDeviceId()}）。
     * 若用实体 save()，绑定操作会递增 {@code @Version}，从而与「租借/归还/维修」
     * 的状态流转争抢同一个版本号 —— 管理员给一辆正在被租的车装设备，
     * 就可能让前台的还车操作莫名报「请刷新后重试」。
     * <p>
     * 本语句只触碰 {@code device_id} 与 {@code iot_online} 两列
     * （两者必须一起写，否则会出现「已装设备却显示未装设备」的错乱），
     * <b>与 status 列集不相交</b>，故不影响状态流转的乐观锁保证。
     * <p>
     * <b>为什么把 iot_online 一并写入而不是留着</b>：
     * {@code bike.iot_online} 是三态的 —— NULL=未装设备、0=离线、1=在线。
     * 绑定设备时若不同步这一列，车辆会停在 NULL，
     * 语义上就变成了「这辆车没装设备」，会误导使用
     * {@code checkRentableByIot} 的租借限制以及列表页的展示。
     * 解绑时同理必须回退为 NULL（回到未装设备态）。
     * <p>
     * {@code clearAutomatically = true}：批量更新绕过持久化上下文。
     *
     * @param bikeId    车辆ID
     * @param deviceId  设备ID；传 null 表示解绑
     * @param iotOnline 在线标记；解绑时必须传 null（回到「未装设备」态）
     * @return 受影响行数
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Bike b set b.deviceId = :deviceId, b.iotOnline = :iotOnline "
            + "where b.id = :bikeId")
    int updateDeviceBinding(@Param("bikeId") Long bikeId,
                           @Param("deviceId") Long deviceId,
                           @Param("iotOnline") Integer iotOnline);

    /**
     * 【对账专用】以 {@code device} 表为权威，一次性抚平所有车辆的在线镜像
     * <p>
     * 绑定关系与在线状态的权威都在 {@code device} 侧，
     * {@code bike.device_id / iot_online} 只是为查询性能而存的镜像。
     * 镜像可能因历史遗留（早期版本绑定时不写 iot_online）、
     * 或异常中断而与权威不一致。
     * <p>
     * 本语句用<b>一条 SQL</b> 完成全量对账，而不是逐个查设备（N+1）：
     * 对「已绑定设备」的车辆，把 {@code iot_online} 校正为设备权威值。
     * 只修正 {@code iot_online}，不写 {@code device_id} ——
     * 后者由绑定/解绑路径负责，避免对账误改绑定关系。
     * <p>
     * <b>作用边界（如实说明）</b>：本语句只处理「device 表存在对应行」的车辆。
     * 至于「车辆镜像有 device_id 但 device 表却没有对应行」的孤儿态，
     * 本语句<b>不处理</b> —— 因为该状态已被 API 层拦死：
     * {@code unbindBike} 会把镜像置空，{@code deleteDevice} 在仍被绑定时拒绝删除。
     * 只清 iot_online 而不清 device_id 只算半个修正，不如不做。
     * <p>
     * <b>绝不触碰 {@code bike.status}</b>：离线不等于空闲可租。
     *
     * @return 实际被修正的行数
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE bike b "
            + "LEFT JOIN device d ON d.bike_id = b.id "
            + "SET b.iot_online = d.online "
            + "WHERE d.id IS NOT NULL AND (b.iot_online IS NULL OR b.iot_online <> d.online)",
            nativeQuery = true)
    int reconcileIotOnlineMirror();
}
