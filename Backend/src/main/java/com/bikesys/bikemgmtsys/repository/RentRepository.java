package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.RentRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 租借记录数据访问层
 * <p>
 * - 继承 JpaRepository：获得 rent_record 表的基础 CRUD
 * - 继承 JpaSpecificationExecutor：支撑租借记录列表的「多条件组合 + 动态拼接」查询
 *   （单号/会员/车辆/状态/时间范围 任意组合，条件为空则该条件不参与 SQL）
 */
public interface RentRepository extends JpaRepository<RentRecord, Long>, JpaSpecificationExecutor<RentRecord> {

    // ==================================================================
    // 一、基础查询
    // ==================================================================

    /**
     * 根据租借单号查询
     * 单号唯一，用于生成单号时的查重校验
     *
     * @param rentNo 租借单号（如 J20240925001）
     * @return 匹配的租借记录（可能为空）
     */
    Optional<RentRecord> findByRentNo(String rentNo);

    /**
     * 判断租借单号是否已存在
     * 相比 findByRentNo 无需查出完整对象、性能更好
     *
     * @param rentNo 租借单号
     * @return true=已存在
     */
    boolean existsByRentNo(String rentNo);

    /**
     * 查询某会员的全部租借记录
     * 用于会员详情页展示租借履历；倒序保证最新在前
     *
     * @param memberId 会员ID
     * @return 该会员的租借记录列表，按 id 倒序
     */
    List<RentRecord> findByMemberIdOrderByIdDesc(Long memberId);

    /**
     * 查询某辆车的全部租借记录
     * 用于车辆详情页展示租借履历；倒序保证最新在前
     *
     * @param bikeId 车辆ID
     * @return 该车的租借记录列表，按 id 倒序
     */
    List<RentRecord> findByBikeIdOrderByIdDesc(Long bikeId);

    /**
     * 判断某车是否存在指定状态的租借记录
     * <p>
     * 核心用途：租借前检查「该车是否已在租借中（status=0）」。
     * 这是车辆状态（bike.status=1 已租出）之外的第二道防线 ——
     * 车辆状态可能被人工改错，但租借记录是账目证据，更可信。
     *
     * @param bikeId 车辆ID
     * @param status 租借状态：0租借中 1已归还 2已取消
     * @return true=存在
     */
    boolean existsByBikeIdAndStatus(Long bikeId, Integer status);

    /**
     * 统计某会员指定状态的租借记录数
     * 用于提示「该会员当前有 N 笔进行中的租借」，避免重复开单时无人察觉
     *
     * @param memberId 会员ID
     * @param status   租借状态
     * @return 记录数
     */
    long countByMemberIdAndStatus(Long memberId, Integer status);

    /**
     * 统计指定状态的租借记录数
     * 状态：0租借中 1已归还 2已取消
     *
     * @param status 租借状态
     * @return 该状态下的记录数
     */
    long countByStatus(Integer status);

    /**
     * 查询指定状态的全部租借记录（按应还时间升序）
     * <p>
     * 归还管理页需要「当前在借清单」，且逾期的应当排在最前便于催还，
     * 因此按 due_time 升序而不是按 id 倒序。
     *
     * @param status 租借状态（通常传 0 租借中）
     * @return 租借记录列表
     */
    List<RentRecord> findByStatusOrderByDueTimeAsc(Integer status);

    /**
     * 统计指定状态中「已逾期」的记录数
     * <p>
     * 逾期无法用 status 表达（它是时间与状态的组合），
     * 因此用 NOW() 在数据库侧比较，避免把全部记录拉到内存再过滤。
     *
     * @param status 租借状态（通常传 0 租借中）
     * @return 逾期记录数
     */
    @Query("select count(r) from RentRecord r where r.status = :status and r.dueTime < :now")
    long countOverdue(@Param("status") Integer status, @Param("now") java.time.LocalDateTime now);

    /**
     * 加行锁读取租借记录（结算类操作用的入口）
     * <p>
     * <b>为什么归还/续租/取消必须走本方法而不是 findById</b>：
     * 结算流程是「读记录 → 算金额 → 写回记录 → 释放押金 → 释放车辆」，
     * 若两个人同时点「确认归还」（前台常见：忙乱中重复点击、或两个窗口），
     * 两边都读到 status=0，都会通过 {@code requireRenting} 校验，
     * 于是租金与逾期费被**入账两次**、押金被**退还两次** ——
     * 这是钱上的错，比界面错乱严重得多，且事后极难对账。
     * <p>
     * {@code PESSIMISTIC_WRITE} 会在该行上加排他锁，后者只能等前者提交，
     * 提交后它读到的是 status=1（已归还），随即被「该记录不允许归还」拦下，
     * 重复结算在业务层面自然消失。
     * <p>
     * 选用悲观锁而非乐观锁：重复结算的冲突概率不低（双击很常见），
     * 乐观锁会让其中一方收到「请重试」的报错 —— 对用户来说
     * 「提示操作失败但其实第一次已经成功了」比「直接告知已完成」更糟。
     * 锁粒度是单行、事务内，不会影响其它车辆的并发租还。
     *
     * @param id 租借记录ID
     * @return 已加锁的租借记录（不存在时为空）
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RentRecord r where r.id = :id")
    Optional<RentRecord> findByIdForUpdate(@Param("id") Long id);

    /**
     * 统计某会员的租借记录总数（不分状态）
     * <p>
     * <b>用于删除会员前的引用校验。</b>本项目实体间不做 JPA 关联映射，
     * 因此 {@code ddl-auto=update} 自动建表时<b>不会生成外键约束</b>，
     * 所以删除有历史记录的会员/车辆在数据库层面不会被拦住 —— 
     * 而一旦删掉，历史租借单上的 member_id 就指向了不存在的会员，
     * 报表里的「会员姓名」全部变成空、会员消费额也无法追溯。
     * 这种错误还会比报错更难发现：数据库没报错，只是数据静默地对不上了。
     * 故引用校验必须由 Service 层显式兵。
     *
     * @param memberId 会员ID
     * @return 租借记录数
     */
    long countByMemberId(Long memberId);

    /**
     * 统计某车辆的租借记录总数（不分状态）
     * 用于删除车辆前的引用校验，理由同 {@link #countByMemberId}。
     *
     * @param bikeId 车辆ID
     * @return 租借记录数
     */
    long countByBikeId(Long bikeId);

    /**
     * 查询某车指定状态的全部租借记录
     * 用于「车辆已出租但无进行中记录」这类脏数据的排查与自愈。
     *
     * @param bikeId 车辆ID
     * @param status 租借状态
     * @return 记录列表
     */
    List<RentRecord> findByBikeIdAndStatus(Long bikeId, Integer status);

    // ==================================================================
    // 二、金额聚合（统计报表「收入与押金统计」口径）
    // ==================================================================

    /**
     * 汇总租金收入（仅已归还的记录）
     * <p>
     * 只统计「已归还」：租借中尚未结算、已取消不产生任何费用，
     * 计入会虚增营业收入。
     *
     * @param status 只统计的状态（通常传 1 已归还）
     * @return 租金合计；无记录时返回 0
     */
    @Query("select coalesce(sum(r.rentFee), 0) from RentRecord r where r.status = :status")
    BigDecimal sumRentFee(@Param("status") Integer status);

    /**
     * 汇总逾期费收入（仅已归还的记录）
     * 取实际收取值（overdue_fee）而非原始计算值，
     * 这样人工减免后的账目才与实际收入一致。
     *
     * @param status 只统计的状态（通常传 1 已归还）
     * @return 逾期费合计；无记录时返回 0
     */
    @Query("select coalesce(sum(r.overdueFee), 0) from RentRecord r where r.status = :status")
    BigDecimal sumOverdueFee(@Param("status") Integer status);

    /**
     * 汇总累计收取的押金（排除已取消的记录）
     * <p>
     * 押金是担保金而非收入，故单独统计、不与营业收入混算。
     * <p>
     * <b>为何排除已取消</b>：取消意味着「这笔租借当作没发生过」（其费用也已置零），
     * 若押金仍计入收取额，会出现「收了 5 笔押金但只有 4 笔租借」的怪异局面。
     * 口径需与「取消不产生费用」保持一致。
     *
     * @return 押金合计；无记录时返回 0
     */
    @Query("select coalesce(sum(r.deposit), 0) from RentRecord r where r.status <> 2")
    BigDecimal sumDepositCollected();

    /**
     * 汇总「在借押金」（仅租借中的记录）
     * 即当前仍由系统代为保管、尚未释放的押金总额，
     * 是随时可能退还给会员的负债，与已实现的收入性质完全不同。
     *
     * @param status 只统计的状态（通常传 0 租借中）
     * @return 在借押金合计；无记录时返回 0
     */
    @Query("select coalesce(sum(r.deposit), 0) from RentRecord r where r.status = :status")
    BigDecimal sumDepositByStatus(@Param("status") Integer status);

    /**
     * 汇总人工减免的逾期费金额
     * = Σ(原始逾期费 - 实际逾期费)，用于暴露「减免了多少」这一管理关注点。
     *
     * @return 减免合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.originalOverdueFee - r.overdueFee), 0)
            from RentRecord r
            where r.originalOverdueFee is not null and r.overdueFee is not null
              and r.originalOverdueFee > r.overdueFee
            """)
    BigDecimal sumWaivedOverdueFee();

    // ==================================================================
    // 三、统计报表专用聚合（按时间范围筛选）
    // ==================================================================

    /**
     * 汇总「未报废车辆」的累计出租时长（利用率的分子）
     * <p>
     * 与分母同口径：分母只算未报废车辆的保有期，分子也必须只算这批车的出租时长，
     * 否则把已报废车辆的历史出租时长算进分子、却把它们的保有期排除在分母外，
     * 会得出大于 100% 的荒唐利用率。
     *
     * @param status 只统计的状态（通常传 1 已归还）
     * @return 未报废车辆的累计出租小时数；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.rentHours), 0)
            from RentRecord r join Bike b on b.id = r.bikeId
            where r.status = :status and b.status <> 3
            """)
    Long sumRentHoursExcludingScrapped(@Param("status") Integer status);

    /**
     * 汇总指定时间范围内收取的押金（按起租时间归属）
     * <p>
     * 排除已取消：取消时押金已全额退还，等于没收过。
     *
     * @param start 起始时间（含）
     * @param end   结束时间（不含）
     * @return 区间内收取的押金合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.deposit), 0)
            from RentRecord r
            where r.status <> 2 and r.rentTime >= :start and r.rentTime < :end
            """)
    BigDecimal sumDepositCollectedBetween(@Param("start") java.time.LocalDateTime start,
                                          @Param("end") java.time.LocalDateTime end);

    /**
     * 汇总区间内已退还的押金（只算已归还）
     * <p>
     * 与「收取押金」同口径：收取押金已排除已取消（取消等于没发生），
     * 因此退还也排除已取消，两侧一致才能让「收取 - 退还 = 仍在手」成立。
     * 按退还时间（即归还时间）归属。
     *
     * @return 区间内退还的押金合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.deposit), 0)
            from RentRecord r
            where r.status = :status and r.returnTime >= :start and r.returnTime < :end
            """)
    BigDecimal sumDepositReleasedBetween(@Param("status") Integer status,
                                         @Param("start") java.time.LocalDateTime start,
                                         @Param("end") java.time.LocalDateTime end);

    /**
     * 按月统计区间内租借单数（租借趋势，按时间范围筛选）
     * 归属口径同 countRentalsGroupByMonth：按起租时间，排除已取消。
     *
     * @return 每行为 [年, 月, 单数] 的三元数组，按时间升序
     */
    @Query("""
            select year(r.rentTime), month(r.rentTime), count(r)
            from RentRecord r
            where r.status <> 2 and r.rentTime >= :start and r.rentTime < :end
            group by year(r.rentTime), month(r.rentTime)
            order by year(r.rentTime), month(r.rentTime)
            """)
    List<Object[]> countRentalsGroupByMonthBetween(@Param("start") java.time.LocalDateTime start,
                                                   @Param("end") java.time.LocalDateTime end);

    /**
     * 按月统计区间内已确认收入（租金 + 逾期费）
     * <p>
     * <b>归属基准：归还时间(return_time)，而非起租时间。</b>
     * 收入在归还结算那一刻才真正落袋，跨月归还的钱应算在「收到的那个月」，
     * 这样才能与收银台的现金对得上账。
     * 注意这与「租借单数趋势」的时间基准（起租时间）不同，
     * 因此前端把单数趋势与收入趋势拆成两张图，避免同一张图混用两个基准。
     * <p>
     * 只统计已归还：在租中的单子收入尚未确认。
     *
     * @return 每行为 [年, 月, 单数, 租金合计, 逾期费合计] 的五元数组，按时间升序
     */
    @Query("""
            select year(r.returnTime), month(r.returnTime), count(r),
                   coalesce(sum(r.rentFee), 0), coalesce(sum(r.overdueFee), 0)
            from RentRecord r
            where r.status = :status and r.returnTime >= :start and r.returnTime < :end
            group by year(r.returnTime), month(r.returnTime)
            order by year(r.returnTime), month(r.returnTime)
            """)
    List<Object[]> sumIncomeGroupByReturnMonthBetween(@Param("status") Integer status,
                                                      @Param("start") java.time.LocalDateTime start,
                                                      @Param("end") java.time.LocalDateTime end);

    /**
     * 按车辆类型统计区间内租借次数（热门车型）
     * 跨表 rent_record → bike → bike_type，排除已取消。
     *
     * @return 每行为 [类型ID, 租借次数, 已结算租金] 的三元数组，按次数倒序
     */
    @Query("""
            select b.typeId, count(r), coalesce(sum(r.rentFee), 0)
            from RentRecord r join Bike b on b.id = r.bikeId
            where r.status <> 2 and r.rentTime >= :start and r.rentTime < :end
            group by b.typeId
            order by count(r) desc
            """)
    List<Object[]> countGroupByBikeTypeBetween(@Param("start") java.time.LocalDateTime start,
                                               @Param("end") java.time.LocalDateTime end);

    /**
     * 按车辆统计区间内租借次数（热门车辆）
     * 排除已取消。
     *
     * @return 每行为 [车辆ID, 租借次数, 已结算租金] 的三元数组，按次数倒序
     */
    @Query("""
            select r.bikeId, count(r), coalesce(sum(r.rentFee), 0)
            from RentRecord r
            where r.status <> 2 and r.rentTime >= :start and r.rentTime < :end
            group by r.bikeId
            order by count(r) desc
            """)
    List<Object[]> countGroupByBikeBetween(@Param("start") java.time.LocalDateTime start,
                                           @Param("end") java.time.LocalDateTime end);

    /**
     * 统计区间内指定状态的租借单数
     *
     * @param status 租借状态：0租借中 1已归还 2已取消
     * @return 该状态的单数
     */
    @Query("""
            select count(r)
            from RentRecord r
            where r.status = :status and r.rentTime >= :start and r.rentTime < :end
            """)
    long countByStatusBetween(@Param("status") Integer status,
                              @Param("start") java.time.LocalDateTime start,
                              @Param("end") java.time.LocalDateTime end);

    /**
     * 汇总区间内已归还单的租金收入
     * <p>
     * 归属基准同 sumIncomeGroupByReturnMonthBetween：按归还时间。
     *
     * @return 租金合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.rentFee), 0)
            from RentRecord r
            where r.status = :status and r.returnTime >= :start and r.returnTime < :end
            """)
    BigDecimal sumRentFeeBetween(@Param("status") Integer status,
                                 @Param("start") java.time.LocalDateTime start,
                                 @Param("end") java.time.LocalDateTime end);

    /**
     * 汇总区间内已归还单的逾期费收入
     * 归属基准同租金：按归还时间。
     *
     * @return 逾期费合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.overdueFee), 0)
            from RentRecord r
            where r.status = :status and r.returnTime >= :start and r.returnTime < :end
            """)
    BigDecimal sumOverdueFeeBetween(@Param("status") Integer status,
                                    @Param("start") java.time.LocalDateTime start,
                                    @Param("end") java.time.LocalDateTime end);

    /**
     * 汇总区间内人工减免的逾期费
     * <p>
     * 减免发生在结算归还时，故按归还时间归属。
     * 减免额 = 原始逾期费 - 实际收取逾期费。
     *
     * @return 区间内减免合计；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.originalOverdueFee - r.overdueFee), 0)
            from RentRecord r
            where r.status = :status and r.returnTime >= :start and r.returnTime < :end
            """)
    BigDecimal sumWaivedOverdueBetween(@Param("status") Integer status,
                                       @Param("start") java.time.LocalDateTime start,
                                       @Param("end") java.time.LocalDateTime end);

    /**
     * 汇总区间内已归还单的出租时长
     *
     * @return 出租小时数；无记录时返回 0
     */
    @Query("""
            select coalesce(sum(r.rentHours), 0)
            from RentRecord r
            where r.status = :status and r.rentTime >= :start and r.rentTime < :end
            """)
    Long sumRentHoursBetween(@Param("status") Integer status,
                             @Param("start") java.time.LocalDateTime start,
                             @Param("end") java.time.LocalDateTime end);
}
