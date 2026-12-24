package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.Telemetry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 遥测历史数据访问层（时序、只追加）
 * <p>
 * <b>刻意不继承 JpaSpecificationExecutor</b>：时序表的查询模式非常固定，
 * 就是「某设备 + 某时间范围」或其组合，用几个语义明确的方法即可，
 * 引入动态拼接反而容易让人写出无时间约束的全表扫描。
 * <p>
 * <b>所有查询方法都强制带时间参数</b>（或显式分页），这是本接口的设计纪律：
 * telemetry 是 IoT 接入后增长最快的表（5 台车 30 秒间隔即约 1.4 万行/天），
 * 任何无界查询都会随运行时间推移而逐渐拖垮系统。
 */
public interface TelemetryRepository extends JpaRepository<Telemetry, Long> {

    /**
     * 查某设备在指定时间范围内的遥测（按时间正序）
     * <p>
     * 用于「查看某车某天的轨迹」。时间范围必填 —— 见接口头部的设计纪律说明。
     *
     * @param deviceId 设备ID
     * @param from     起始接收时间（含）
     * @param to       结束接收时间（含）
     * @return 按 received_at 正序排列的遥测记录
     */
    List<Telemetry> findByDeviceIdAndReceivedAtBetweenOrderByReceivedAtAsc(
            Long deviceId, LocalDateTime from, LocalDateTime to);

    /**
     * 查某设备最新的 N 条遥测（按时间倒序）
     * <p>
     * 分页参数必传且由调用方限制上限，用于「实时监控」页面展示最近若干条。
     * 通过 {@link Pageable} 限制条数，避免返回整个历史。
     *
     * @param deviceId 设备ID
     * @param pageable 分页参数（调用方必须设置较小的 size）
     * @return 按 received_at 倒序的遥测记录
     */
    List<Telemetry> findByDeviceIdOrderByReceivedAtDesc(Long deviceId, Pageable pageable);

    /**
     * 统计某设备在指定时间范围内的上报条数
     * 用于「设备是否真的在按时上报」的可用性核查（如某车今天只报了 3 条，说明有异常）
     *
     * @param deviceId 设备ID
     * @param from     起始时间（含）
     * @param to       结束时间（含）
     * @return 上报条数
     */
    long countByDeviceIdAndReceivedAtBetween(Long deviceId, LocalDateTime from, LocalDateTime to);

    /**
     * 统计某设备的遥测条数
     * <p>
     * 删除设备前的引用校验：设备一旦上报过数据，删除会让历史遥测失去归属。
     *
     * @param deviceId 设备ID
     * @return 条数
     */
    long countByDeviceId(Long deviceId);

    /**
     * 删除指定时间之前的遥测（数据保留期清理）
     * <p>
     * 方案 §9 阶段 5 的数据治理入口。用批量删除而非逐条删除：
     * 待清理的数据量可能是百万级，逐条 delete 会产生同样数量的 SQL 与事务日志。
     * <p>
     * {@code clearAutomatically = true}：批量删除绕过了一级缓存，
     * 若同一事务中此前加载过 Telemetry 实体，缓存里会残留已删除的行，
     * 导致后续读取拿到「已不存在的数据」。清空缓存可避免这种不一致。
     * <p>
     * <b>注意</b>：调用方必须分批执行（每次删一部分）并控制单次删除量，
     * 否则一次性删除大量数据会造成长事务与锁表。
     *
     * @param before 时间界限，删除 received_at 早于该值的记录
     * @return 删除的行数
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Telemetry t where t.receivedAt < :before")
    int deleteByReceivedAtBefore(@Param("before") LocalDateTime before);

    /**
     * 删除指定设备的全部遥测
     * 设备退役且确认不再需要其历史数据时使用。
     * 注意：这是不可逆操作，Service 层应要求显式确认。
     *
     * @param deviceId 设备ID
     * @return 删除的行数
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Telemetry t where t.deviceId = :deviceId")
    int deleteByDeviceId(@Param("deviceId") Long deviceId);
}
