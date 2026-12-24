package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.RepairRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 维修保养记录数据访问层
 * <p>
 * - 继承 JpaRepository：获得 repair_record 表的基础 CRUD
 * - 继承 JpaSpecificationExecutor：支撑维修单列表的「多条件组合 + 动态拼接」查询
 *   （单号/车辆编号/故障类型/状态 任意组合，条件为空则该条件不参与 SQL）
 */
public interface RepairRepository extends JpaRepository<RepairRecord, Long>, JpaSpecificationExecutor<RepairRecord> {

    /**
     * 根据维修单号查询
     * 单号唯一，用于生成单号时的查重校验
     *
     * @param repairNo 维修单号（如 R20240925001）
     * @return 匹配的维修单（可能为空）
     */
    Optional<RepairRecord> findByRepairNo(String repairNo);

    /**
     * 判断维修单号是否已存在
     * 相比 findByRepairNo 无需查出完整对象、性能更好
     *
     * @param repairNo 维修单号
     * @return true=已存在
     */
    boolean existsByRepairNo(String repairNo);

    /**
     * 查询某辆车的全部维修历史（含进行中与已结束）
     * 用于车辆详情页展示该车的维修履历；倒序保证最新在前
     *
     * @param bikeId 车辆ID
     * @return 该车的维修单列表，按 id 倒序
     */
    List<RepairRecord> findByBikeIdOrderByIdDesc(Long bikeId);

    /**
     * 判断某车是否存在指定状态的维修单
     * 核心用途：新建维修单前检查「是否已有进行中的维修单」，
     * 避免同一辆车同时挂多张维修中单据导致状态还原时互相干扰。
     *
     * @param bikeId 车辆ID
     * @param status 维修单状态：0维修中 1已完成 2判定报废
     * @return true=存在
     */
    boolean existsByBikeIdAndStatus(Long bikeId, Integer status);

    /**
     * 统计某车辆的维修单总数（不分状态）
     * <p>
     * 用于删除车辆前的引用校验。本项目实体间不做 JPA 关联映射，
     * 自动建表不会生成外键，删除有维修履历的车辆在数据库层不会被拦住，
     * 却会让历史维修单变成「车辆编号已删除车辆」的孤立记录，
     * 维修成本统计随之失真。故校验必须显式做在 Service 层。
     *
     * @param bikeId 车辆ID
     * @return 维修单数
     */
    long countByBikeId(Long bikeId);

    /**
     * 统计指定状态的维修单数量
     * 维修单状态：0维修中 1已完成 2判定报废
     *
     * @param status 维修单状态
     * @return 该状态下的维修单数
     */
    long countByStatus(Integer status);

    // ==================================================================
    // 统计报表专用（按时间范围筛选）
    // ==================================================================

    /**
     * 按月统计报修量与维修费用（维修成本趋势）
     * <p>
     * 一次查询同时得到两个不同口径的数字：
     * - 「报修量」count(r) 统计<b>全部状态</b>：报修量反映「送修频率」，
     *   维修中的单子也是真实发生的送修，不能因为没有完工就不算。
     * - 「维修费用」只累加 <b>已完成</b>(status=1)：维修中尚未定价、
     *   判定报废通常不产生费用，计入会低估真实成本。
     * <p>
     * 按报修日期(report_date)归属月份，而非完工日期：
     * 成本分析关注「什么时候送修的」，用完工日期会把跨月维修算到下个月。
     *
     * @param start 起始日期（含）
     * @param end   结束日期（含）
     * @return 每行为 [年, 月, 报修单数, 维修费用] 的四元数组，按时间升序
     */
    @Query("""
            select year(r.reportDate), month(r.reportDate), count(r),
                   coalesce(sum(case when r.status = 1 then r.cost else 0 end), 0)
            from RepairRecord r
            where r.reportDate >= :start and r.reportDate <= :end
            group by year(r.reportDate), month(r.reportDate)
            order by year(r.reportDate), month(r.reportDate)
            """)
    List<Object[]> sumMonthlyBetween(@Param("start") LocalDate start, @Param("end") LocalDate end);

    /**
     * 按故障类型统计单数与费用（故障类型分布）
     * 单数与费用同样分两口径：单数含全部状态，费用只含已完成。
     *
     * @return 每行为 [故障类型, 单数, 维修费用] 的三元数组，按单数倒序
     */
    @Query("""
            select r.faultType, count(r),
                   coalesce(sum(case when r.status = 1 then r.cost else 0 end), 0)
            from RepairRecord r
            where r.reportDate >= :start and r.reportDate <= :end
            group by r.faultType
            order by count(r) desc
            """)
    List<Object[]> countGroupByFaultTypeBetween(@Param("start") LocalDate start,
                                                @Param("end") LocalDate end);

    /**
     * 按车辆统计送修次数与费用（高频故障车）
     * 用于找出「反复出问题」的车，是判定车辆该不该报废的关键依据。
     *
     * @return 每行为 [车辆ID, 送修次数, 维修费用] 的三元数组，按次数倒序
     */
    @Query("""
            select r.bikeId, count(r),
                   coalesce(sum(case when r.status = 1 then r.cost else 0 end), 0)
            from RepairRecord r
            where r.reportDate >= :start and r.reportDate <= :end
            group by r.bikeId
            order by count(r) desc
            """)
    List<Object[]> countGroupByBikeBetween(@Param("start") LocalDate start,
                                           @Param("end") LocalDate end);

    /**
     * 统计区间内报修单数（全部状态）
     *
     * @return 报修单数
     */
    @Query("select count(r) from RepairRecord r where r.reportDate >= :start and r.reportDate <= :end")
    long countBetween(@Param("start") LocalDate start, @Param("end") LocalDate end);

    /**
     * 汇总区间内已完成维修费用
     *
     * @return 维修费用合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(case when r.status = 1 then r.cost else 0 end), 0)
            from RepairRecord r
            where r.reportDate >= :start and r.reportDate <= :end
            """)
    BigDecimal sumCostBetween(@Param("start") LocalDate start, @Param("end") LocalDate end);
}
