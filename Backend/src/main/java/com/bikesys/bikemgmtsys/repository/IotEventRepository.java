package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.IotEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 设备事件数据访问层
 * <p>
 * 本接口最重要的是 {@link #tryClaimEvent} ——<b>幂等锚点的实现</b>。
 * 设计说明见 docs/物联网接入方案.md §4 步骤③。
 */
public interface IotEventRepository extends JpaRepository<IotEvent, Long>, JpaSpecificationExecutor<IotEvent> {

    /**
     * 【幂等锚点】尝试「占位」一条事件，返回 1 表示首次收到、0 表示重复投递
     * <p>
     * <b>为什么不用 JPA 的 save + 捕获唯一约束异常</b>：
     * 一旦 flush 抛出 DataIntegrityViolationException，当前事务就被标记为
     * rollback-only，之后任何操作（包括查询）都无法继续，整个事务只能回滚 ——
     * 而「重复投递」是<b>预期内的正常情况</b>，不该以异常+回滚的方式处理。
     * <p>
     * <b>⭐ 为什么是 INSERT IGNORE 而不是 ON DUPLICATE KEY UPDATE id = id</b>
     * （这一条是实测得出的，与直觉相反，请勿改回）：
     * <table border="1">
     *   <tr><th>语句</th><th>mysql CLI</th><th>Connector/J（本项目实际用的）</th></tr>
     *   <tr><td>{@code ON DUPLICATE KEY UPDATE id = id}</td><td>1 / <b>0</b></td>
     *       <td>1 / <b>1</b> ❌ 无法区分</td></tr>
     *   <tr><td>{@code INSERT IGNORE}</td><td>1 / <b>0</b></td>
     *       <td>1 / <b>0</b> ✓ 可用</td></tr>
     * </table>
     * 原因是 Connector/J 默认带上 CLIENT_FOUND_ROWS 标志：
     * 「无变更的 ON DUPLICATE KEY UPDATE」返回的是<b>找到的行数(1)</b>，
     * 而不是<b>实际变更的行数(0)</b>。因此它无法用来判断是否重复，
     * 会导致重复投递被当成首次收到 —— 幂等机制形同虚设。
     * （详见 Backend/target/iot-ingest-e2e.py 的验证；这个坑已在代码层面踩过一次。）
     * <p>
     * <b>INSERT IGNORE 会吞掉其他错误吗</b>：会（它把错误降级为警告），
     * 因此调用方必须保证传入值本身合法。现状已满足：
     * {@code boot_id}/{@code event_type} 的长度在 {@code IotUplinkMessage.parse}
     * 里已做硬校验（否则可能被静默截断，导致不同会话号相撞），
     * 其余列均由服务端生成，类型与长度可控。
     * <p>
     * <b>返回值语义</b>：
     * <ul>
     *   <li>1 → 成功插入新行，这是首次收到该事件，可以继续业务处理</li>
     *   <li>0 → 命中唯一键 uk_event_dedup，是重复投递，调用方必须立即放弃处理</li>
     * </ul>
     * <p>
     * <b>调用方注意</b>：本方法所在事务一旦提交，该事件就被永久占位。
     * 因此业务处理必须放在<b>后面的独立事务</b>中（见方案 §4 步骤③与⑥），
     * 否则业务处理失败回滚会连占位一起撤销，重复包将被再次处理，幂等失效。
     *
     * @param deviceId   设备ID
     * @param bikeId     当时的绑定车辆ID（可空）
     * @param eventType  事件类型
     * @param bootId     设备开机会话号
     * @param seq        设备上报序号
     * @param reportedAt 设备上报时间（不可信，仅记录）
     * @param receivedAt 服务端接收时间（可信）
     * @return 1=首次（继续处理），0=重复（放弃处理）
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "INSERT IGNORE INTO iot_event "
            + "(device_id, bike_id, event_type, boot_id, seq, reported_at, received_at, processed) "
            + "VALUES (:deviceId, :bikeId, :eventType, :bootId, :seq, :reportedAt, :receivedAt, 0)",
            nativeQuery = true)
    int tryClaimEvent(@Param("deviceId") Long deviceId,
                      @Param("bikeId") Long bikeId,
                      @Param("eventType") String eventType,
                      @Param("bootId") String bootId,
                      @Param("seq") Long seq,
                      @Param("reportedAt") LocalDateTime reportedAt,
                      @Param("receivedAt") LocalDateTime receivedAt);

    /**
     * 按幂等键查询事件
     * <p>
     * 用途：{@link #tryClaimEvent} 之后取回刚占位的那行记录（因为原生 INSERT
     * 不回传自增主键），以便后续把 rent_id / processed 等处理结果写回去。
     * <p>
     * 也用于「该事件是否已处理过」的排查与展示。
     *
     * @param deviceId 设备ID
     * @param bootId   设备开机会话号
     * @param seq      设备上报序号
     * @return 匹配的事件（可能为空）
     */
    Optional<IotEvent> findByDeviceIdAndBootIdAndSeq(Long deviceId, String bootId, Long seq);

    /**
     * 查某设备的事件（按接收时间倒序，带分页上限）
     * 用于设备详情页展示该设备的事件历史
     *
     * @param deviceId 设备ID
     * @param pageable 分页参数（调用方须限制 size）
     * @return 事件列表
     */
    List<IotEvent> findByDeviceIdOrderByReceivedAtDesc(Long deviceId, Pageable pageable);

    /**
     * 统计某设备的事件条数
     * <p>
     * 删除设备前的引用校验：事件是幂等锚点，删除会让「是否已处理过」失去依据。
     *
     * @param deviceId 设备ID
     * @return 条数
     */
    long countByDeviceId(Long deviceId);

    /**
     * 统计指定处理状态的事件数
     * 用于监控「处理失败」的事件（processed=2），失败堆积意味着设备上报
     * 与业务规则不匹配，需要人工介入排查。
     *
     * @param processed 处理状态：0待处理 1已处理 2处理失败
     * @return 事件数量
     */
    long countByProcessed(Integer processed);

    /**
     * 统计指定时间范围内的事件数
     * 用于设备活跃度统计（如「本周共收到多少设备事件」）
     *
     * @param from 起始时间（含）
     * @param to   结束时间（含）
     * @return 事件数量
     */
    long countByReceivedAtBetween(LocalDateTime from, LocalDateTime to);

    /**
     * 删除指定时间之前的事件（数据保留期清理）
     * <p>
     * ⚠️ <b>清理本表会削弱幂等保护的持续时间</b>：唯一键只对「仍在库中」的事件生效。
     * 若设备在事件被清理后重发同一个 seq（例如设备长期离线后补发陈旧报文），
     * 会被当成新事件处理。因此保留期必须显著长于任何可能的设备离线补发窗口，
     * 且 Qos1 的重复投递通常发生在秒级，实际风险很低 —— 但需知悉此边界。
     *
     * @param before 删除 received_at 早于该值的记录
     * @return 删除的行数
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from IotEvent e where e.receivedAt < :before")
    int deleteByReceivedAtBefore(@Param("before") LocalDateTime before);
}
