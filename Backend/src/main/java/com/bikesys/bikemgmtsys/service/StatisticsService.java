package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.RankItemVO;
import com.bikesys.bikemgmtsys.dto.StatusCountVO;
import com.bikesys.bikemgmtsys.dto.TrendItemVO;
import com.bikesys.bikemgmtsys.dto.TypeCountVO;
import com.bikesys.bikemgmtsys.dto.UtilizationVO;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.RentRecord;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.RentRepository;
import com.bikesys.bikemgmtsys.repository.RepairRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 统计报表服务
 * <p>
 * 覆盖四个维度：车辆概况与利用率、租借趋势与热门车型、收入与押金统计、维修成本与故障分析。
 * <p>
 * <b>本类最重要的设计约束是「时间归属口径必须显式且一致」</b>，因为同一个数字
 * 用不同口径算出来会不一样，而报表的口径错误往往比功能错误更难发现
 * （页面正常显示、数字也像个数字，只是错了）。因此：
 * <ul>
 *   <li><b>单数类</b>指标一律按<b>起租时间</b>归属 —— 回答「顾客什么时候来租车」</li>
 *   <li><b>金额类</b>指标一律按<b>归还时间</b>归属 —— 回答「钱什么时候收到」</li>
 *   <li>两者<b>绝不混入同一张图</b>，否则同一条曲线里混着两个时间基准</li>
 *   <li>「已取消」的租借一律排除：取消等于这笔租借从未发生（费用清零、押金退还）</li>
 * </ul>
 * 每个返回结构中都带 {@code note} 字段说明当前口径，前端直接展示，
 * 避免使用者按自己的理解去揣测数字含义。
 */
@Service
public class StatisticsService {

    // ==================================================================
    // 常量
    // ==================================================================

    /** 车辆状态：0空闲可租 1已租出 2维修中 3已报废 */
    private static final int BIKE_AVAILABLE = 0;
    private static final int BIKE_RENTED = 1;
    private static final int BIKE_REPAIRING = 2;
    private static final int BIKE_SCRAPPED = 3;

    /** 时间范围类型 */
    public static final String RANGE_THIS_MONTH = "THIS_MONTH";
    public static final String RANGE_LAST_3_MONTHS = "LAST_3_MONTHS";
    public static final String RANGE_LAST_12_MONTHS = "LAST_12_MONTHS";
    public static final String RANGE_CUSTOM = "CUSTOM";

    /** 默认时间范围：近 12 个月（可看出完整年度波动） */
    private static final String DEFAULT_RANGE = RANGE_LAST_12_MONTHS;

    /**
     * 自定义范围上限（月）
     * 不设上限的话，前端传个 1900-01-01 就会让按月补零的循环生成上千个点，
     * 图表面目全非、后端也白做无用功。
     */
    private static final int MAX_RANGE_MONTHS = 120;

    /** 排行榜取前 N 名 */
    private static final int TOP_N = 10;

    /** 无数据时的空值展示 */
    private static final String NO_DATA = "暂无数据";

    private final BikeRepository bikeRepository;
    private final RentRepository rentRepository;
    private final RepairRepository repairRepository;
    private final BikeTypeService bikeTypeService;

    public StatisticsService(BikeRepository bikeRepository,
                             RentRepository rentRepository,
                             RepairRepository repairRepository,
                             BikeTypeService bikeTypeService) {
        this.bikeRepository = bikeRepository;
        this.rentRepository = rentRepository;
        this.repairRepository = repairRepository;
        this.bikeTypeService = bikeTypeService;
    }

    // ==================================================================
    // 时间范围
    // ==================================================================

    /**
     * 解析后的时间区间（闭区间语义，均为「含首含尾」对外表达）
     * <p>
     * 同时提供日期与时间两种形态：维修按 report_date（DATE）筛选、
     * 租借按 rent_time（DATETIME）筛选，两者需要的类型不同。
     * {@code endExclusive} 是给 DATETIME 用的开区间右端（次日零点），
     * 这样「截止今天」能把今天全天的记录都包含进来，
     * 而不是漏掉今天 00:00 之后的全部数据。
     */
    public record DateRange(LocalDate startDate,
                            LocalDate endDate,
                            LocalDateTime startInclusive,
                            LocalDateTime endExclusive) {
    }

    /**
     * 把前端传来的范围类型解析成具体日期区间
     *
     * @param rangeType   范围类型，为空时用默认值（近 12 个月）
     * @param customStart 自定义起始日期（rangeType=CUSTOM 时必填）
     * @param customEnd   自定义结束日期（rangeType=CUSTOM 时必填）
     * @return 解析后的区间
     */
    public DateRange resolveRange(String rangeType, LocalDate customStart, LocalDate customEnd) {
        String type = (rangeType == null || rangeType.isBlank()) ? DEFAULT_RANGE : rangeType.trim().toUpperCase();
        LocalDate today = LocalDate.now();
        LocalDate firstDayOfThisMonth = today.withDayOfMonth(1);

        LocalDate start;
        LocalDate end;
        switch (type) {
            case RANGE_THIS_MONTH -> {
                start = firstDayOfThisMonth;
                end = today;
            }
            case RANGE_LAST_3_MONTHS -> {
                // 含本月在内共 3 个月：本月 + 前 2 个月
                start = firstDayOfThisMonth.minusMonths(2);
                end = today;
            }
            case RANGE_LAST_12_MONTHS -> {
                start = firstDayOfThisMonth.minusMonths(11);
                end = today;
            }
            case RANGE_CUSTOM -> {
                if (customStart == null || customEnd == null) {
                    throw new BizException("自定义时间范围必须同时提供开始日期与结束日期");
                }
                start = customStart;
                end = customEnd;
                if (start.isAfter(end)) {
                    throw new BizException("开始日期不能晚于结束日期");
                }
            }
            default -> throw new BizException("不支持的时间范围类型：" + rangeType);
        }

        long months = YearMonth.from(start).until(YearMonth.from(end), java.time.temporal.ChronoUnit.MONTHS);
        if (months > MAX_RANGE_MONTHS) {
            throw new BizException("时间范围过大，最长支持 " + MAX_RANGE_MONTHS + " 个月（当前约 " + months + " 个月）");
        }

        return buildRange(start, end);
    }

    private DateRange buildRange(LocalDate start, LocalDate end) {
        return new DateRange(start, end, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
    }

    /**
     * 时间范围字典（前端下拉框）
     */
    public List<Map<String, Object>> rangeOptions() {
        List<Map<String, Object>> options = new ArrayList<>();
        options.add(option(RANGE_THIS_MONTH, "本月"));
        options.add(option(RANGE_LAST_3_MONTHS, "近 3 个月"));
        options.add(option(RANGE_LAST_12_MONTHS, "近 12 个月"));
        options.add(option(RANGE_CUSTOM, "自定义区间"));
        return options;
    }

    private Map<String, Object> option(String value, String label) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", value);
        m.put("label", label);
        return m;
    }

    // ==================================================================
    // 一、车辆概况与利用率
    // ==================================================================

    /**
     * 车辆概况（全历史，不受时间范围影响）
     * <p>
     * 含车辆总数、状态分布、类型分布与利用率。
     * 这些是「车队现状」，与时间范围无关，因此这个接口不接收范围参数 ——
     * 刻意不接收，而不是接收后忽略，避免前端误以为切范围会影响它。
     */
    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();

        long total = bikeRepository.count();
        result.put("totalBikes", total);
        result.put("availableBikes", bikeRepository.countByStatus(BIKE_AVAILABLE));
        result.put("rentedBikes", bikeRepository.countByStatus(BIKE_RENTED));
        result.put("repairingBikes", bikeRepository.countByStatus(BIKE_REPAIRING));
        result.put("scrappedBikes", bikeRepository.countByStatus(BIKE_SCRAPPED));

        // 状态分布（复用既有 VO，前端无需再维护一份状态字典）
        List<StatusCountVO> statusDist = List.of(
                new StatusCountVO(BIKE_AVAILABLE, "空闲可租", bikeRepository.countByStatus(BIKE_AVAILABLE)),
                new StatusCountVO(BIKE_RENTED, "已租出", bikeRepository.countByStatus(BIKE_RENTED)),
                new StatusCountVO(BIKE_REPAIRING, "维修中", bikeRepository.countByStatus(BIKE_REPAIRING)),
                new StatusCountVO(BIKE_SCRAPPED, "已报废", bikeRepository.countByStatus(BIKE_SCRAPPED)));
        result.put("statusDist", statusDist);

        // 类型分布（以类型表为基准左连，没有车辆的类型也会返回 0）
        List<TypeCountVO> typeDist = bikeTypeService.countGroupByType();
        result.put("typeDist", typeDist);

        result.put("utilization", utilization());
        return result;
    }

    /**
     * 车辆利用率（<b>全历史指标</b>）
     * <p>
     * <pre>
     *   利用率 = 累计出租时长 ÷ 可租总时长
     *   可租总时长 = Σ(每辆未报废车辆 从入库至今的小时数)
     * </pre>
     * <b>分子分母都是全历史，与页面选择的时间范围无关</b>。
     * 分母的语义是「这些车被拥有以来一共多长时间」，本身就是累计量；
     * 若把分母截成近 3 个月、却把分子留成全部历史，会算出大于 100% 的值。
     * 前端必须把它单独标注为「全部历史」。
     * <p>
     * <b>分母排除已报废车辆</b>：报废车已无法产生收入，其保有期留在分母中
     * 会永久拖低利用率（本项目 5 辆车中 2 辆报废，占 40%）。
     * 分子同步排除报废车的历史出租时长，保证两侧口径一致 ——
     * 否则会出现「分子含报废车时长、分母不含其保有期」的错配，
     * 极端情况下利用率会超过 100%。
     */
    public UtilizationVO utilization() {
        LocalDateTime now = LocalDateTime.now();

        // 分母：未报废车辆的保有期时长之和
        List<Bike> activeBikes = bikeRepository.findByStatusNot(BIKE_SCRAPPED);
        BigDecimal availableHours = BigDecimal.ZERO;
        for (Bike bike : activeBikes) {
            // 优先取「入库/购买日期」——它才是车辆真正开始可租的时刻；
            // 退而求其次用建档时间（created_at），两者都没有则无法计入分母
            LocalDate from = bike.getPurchaseDate();
            if (from == null && bike.getCreatedAt() != null) {
                from = bike.getCreatedAt().toLocalDate();
            }
            if (from == null) {
                continue;
            }
            long hours = Duration.between(from.atStartOfDay(), now).toHours();
            if (hours > 0) {
                availableHours = availableHours.add(BigDecimal.valueOf(hours));
            }
        }

        // 分子：已归还单的出租时长（排除报废车辆）
        BigDecimal rentedHours = decimal(rentRepository.sumRentHoursExcludingScrapped(RentRecord.STATUS_RETURNED));

        // 分子补充：在租中车辆「正在占用」的时长
        // 若不计入，一辆刚租出去的车对利用率的贡献为 0，会低估真实使用强度
        LocalDateTime rentingBase = now;
        List<RentRecord> renting = rentRepository.findByStatusOrderByDueTimeAsc(RentRecord.STATUS_RENTING);
        if (!renting.isEmpty()) {
            Set<Long> bikeIds = renting.stream()
                    .map(RentRecord::getBikeId)
                    .filter(java.util.Objects::nonNull)
                    .collect(Collectors.toSet());
            Map<Long, Integer> statusMap = new HashMap<>();
            for (Bike b : bikeRepository.findAllById(bikeIds)) {
                statusMap.put(b.getId(), b.getStatus());
            }
            for (RentRecord r : renting) {
                Integer st = statusMap.get(r.getBikeId());
                if (st == null || st == BIKE_SCRAPPED || r.getRentTime() == null) {
                    continue;
                }
                rentedHours = rentedHours.add(BigDecimal.valueOf(ceilHours(r.getRentTime(), rentingBase)));
            }
        }
        rentedHours = money(rentedHours);

        double rate = 0d;
        if (availableHours.compareTo(BigDecimal.ZERO) > 0) {
            rate = rentedHours.multiply(BigDecimal.valueOf(100))
                    .divide(availableHours, 1, RoundingMode.HALF_UP)
                    .doubleValue();
        }

        BigDecimal avg = activeBikes.isEmpty()
                ? BigDecimal.ZERO
                : rentedHours.divide(BigDecimal.valueOf(activeBikes.size()), 1, RoundingMode.HALF_UP);

        return new UtilizationVO(activeBikes.size(), rentedHours, money(availableHours), rate, avg);
    }

    // ==================================================================
    // 二、租借趋势与热门车型
    // ==================================================================

    /**
     * 租借趋势与热门车型
     * <p>
     * 返回三条<b>彼此时间基准一致</b>的序列：单数序列按起租时间、
     * 收入序列按归还时间，分别独立成列，不混入同一条曲线。
     */
    public Map<String, Object> rentAnalysis(DateRange range) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<YearMonth> axis = monthAxis(range);

        // ---- 序列一：租借单数（按起租时间，排除已取消）----
        Map<YearMonth, long[]> countMap = new HashMap<>();
        for (Object[] row : rentRepository.countRentalsGroupByMonthBetween(range.startInclusive(), range.endExclusive())) {
            YearMonth ym = YearMonth.of(intg(row[0]), intg(row[1]));
            countMap.put(ym, new long[]{lng(row[2])});
        }
        List<TrendItemVO> rentalTrend = new ArrayList<>();
        for (YearMonth ym : axis) {
            long[] c = countMap.get(ym);
            rentalTrend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), c == null ? 0 : c[0],
                    BigDecimal.ZERO, BigDecimal.ZERO));
        }
        result.put("rentalTrend", rentalTrend);

        // ---- 序列二：已确认收入（按归还时间）----
        Map<YearMonth, Object[]> incomeMap = new HashMap<>();
        for (Object[] row : rentRepository.sumIncomeGroupByReturnMonthBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive())) {
            incomeMap.put(YearMonth.of(intg(row[0]), intg(row[1])), row);
        }
        List<TrendItemVO> incomeTrend = new ArrayList<>();
        for (YearMonth ym : axis) {
            Object[] row = incomeMap.get(ym);
            if (row == null) {
                incomeTrend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), 0,
                        BigDecimal.ZERO, BigDecimal.ZERO));
            } else {
                incomeTrend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), lng(row[2]),
                        decimal(row[3]), decimal(row[4])));
            }
        }
        result.put("incomeTrend", incomeTrend);

        // ---- 热门车型（按租借次数）----
        List<Object[]> typeRows = rentRepository.countGroupByBikeTypeBetween(range.startInclusive(), range.endExclusive());
        List<RankItemVO> typeRank = new ArrayList<>();
        List<Long> typeIds = new ArrayList<>();
        for (Object[] row : typeRows) {
            if (row[0] == null) {
                continue;
            }
            typeIds.add(((Number) row[0]).longValue());
        }
        Map<Long, String> typeNames = bikeTypeService.getTypeNameMap(typeIds);
        for (Object[] row : typeRows) {
            if (row[0] == null) {
                continue;
            }
            Long typeId = ((Number) row[0]).longValue();
            typeRank.add(RankItemVO.of(String.valueOf(typeId),
                    typeNames.getOrDefault(typeId, "未知车型"),
                    lng(row[1]), decimal(row[2])));
        }
        result.put("hotTypes", topN(typeRank));

        // ---- 热门车辆（按租借次数）----
        List<Object[]> bikeRows = rentRepository.countGroupByBikeBetween(range.startInclusive(), range.endExclusive());
        List<Long> bikeIds = new ArrayList<>();
        for (Object[] row : bikeRows) {
            if (row[0] != null) {
                bikeIds.add(((Number) row[0]).longValue());
            }
        }
        Map<Long, String> bikeNos = new HashMap<>();
        for (Bike b : bikeRepository.findAllById(bikeIds)) {
            bikeNos.put(b.getId(), b.getBikeNo());
        }
        List<RankItemVO> bikeRank = new ArrayList<>();
        for (Object[] row : bikeRows) {
            if (row[0] == null) {
                continue;
            }
            Long bikeId = ((Number) row[0]).longValue();
            bikeRank.add(RankItemVO.of(String.valueOf(bikeId),
                    bikeNos.getOrDefault(bikeId, "已删除车辆"),
                    lng(row[1]), decimal(row[2])));
        }
        result.put("hotBikes", topN(bikeRank));

        // ---- 汇总（全部按起租时间，与单数序列同基准）----
        Map<String, Object> summary = new LinkedHashMap<>();
        long totalRentals = rentalTrend.stream().mapToLong(TrendItemVO::getCount).sum();
        summary.put("totalRentals", totalRentals);
        summary.put("rentingCount", rentRepository.countByStatusBetween(
                RentRecord.STATUS_RENTING, range.startInclusive(), range.endExclusive()));
        summary.put("returnedCount", rentRepository.countByStatusBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive()));
        summary.put("canceledCount", rentRepository.countByStatusBetween(
                RentRecord.STATUS_CANCELED, range.startInclusive(), range.endExclusive()));
        long rentedHours = nullSafe(rentRepository.sumRentHoursBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive()));
        summary.put("rentedHours", rentedHours);
        // 平均单次时长：只对已归还单有意义（在租单没有最终时长）
        long returned = ((Number) summary.get("returnedCount")).longValue();
        summary.put("avgHours", returned > 0
                ? BigDecimal.valueOf(rentedHours).divide(BigDecimal.valueOf(returned), 1, RoundingMode.HALF_UP)
                : BigDecimal.ZERO);
        result.put("summary", summary);

        // 口径说明交给前端展示，避免使用者自行揣测
        result.put("note", "单数与热门榜按「起租时间」统计，收入按「归还时间」统计；已取消的租借不计入。");
        result.put("range", rangeInfo(range));
        return result;
    }

    // ==================================================================
    // 三、收入与押金统计
    // ==================================================================

    /**
     * 收入与押金统计
     * <p>
     * <b>收入按归还时间归属</b>：钱在归还结算那一刻才真正落袋，
     * 跨月归还的租金算在「收到的那个月」，这样才与收银台现金对得上账。
     * <p>
     * 押金分两个<b>方向不同、时间基准也不同</b>的流量，因此分开呈现、
     * 不做相减：
     * <ul>
     *   <li>收取押金 —— 发生在<b>起租</b>时（现金流入）</li>
     *   <li>退还押金 —— 发生在<b>归还</b>时（现金流出）</li>
     * </ul>
     * 两者若相减，得到的是一个把不同时点的流量混在一起的数字，无法解读。
     * 「当前在手押金」改用<b>时点值</b>（租借中记录的押金之和），含义明确无歧义。
     */
    public Map<String, Object> revenueAnalysis(DateRange range) {
        Map<String, Object> result = new LinkedHashMap<>();

        // ---- 收入（按归还时间）----
        BigDecimal rentIncome = decimal(rentRepository.sumRentFeeBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive()));
        BigDecimal overdueIncome = decimal(rentRepository.sumOverdueFeeBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive()));
        long settledCount = rentRepository.countByStatusBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive());

        Map<String, Object> income = new LinkedHashMap<>();
        income.put("rentIncome", money(rentIncome));
        income.put("overdueIncome", money(overdueIncome));
        income.put("totalIncome", money(rentIncome.add(overdueIncome)));
        income.put("settledCount", settledCount);
        income.put("avgPerOrder", settledCount > 0
                ? money(rentIncome.add(overdueIncome).divide(BigDecimal.valueOf(settledCount), 2, RoundingMode.HALF_UP))
                : BigDecimal.ZERO);
        result.put("income", income);

        // ---- 减免（少收的钱也应当被看见）----
        BigDecimal waived = decimal(rentRepository.sumWaivedOverdueBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive()));
        result.put("waivedOverdue", money(waived));

        // ---- 押金 ----
        Map<String, Object> deposit = new LinkedHashMap<>();
        deposit.put("collected", money(decimal(rentRepository.sumDepositCollectedBetween(
                range.startInclusive(), range.endExclusive()))));
        deposit.put("released", money(decimal(rentRepository.sumDepositReleasedBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive()))));
        // 时点值：当前仍押在租借中的押金
        deposit.put("heldNow", money(decimal(rentRepository.sumDepositByStatus(RentRecord.STATUS_RENTING))));
        deposit.put("heldRentals", rentRepository.countByStatus(RentRecord.STATUS_RENTING));
        result.put("deposit", deposit);

        // ---- 月度收入趋势（按归还时间）----
        Map<YearMonth, Object[]> incomeMap = new HashMap<>();
        for (Object[] row : rentRepository.sumIncomeGroupByReturnMonthBetween(
                RentRecord.STATUS_RETURNED, range.startInclusive(), range.endExclusive())) {
            incomeMap.put(YearMonth.of(intg(row[0]), intg(row[1])), row);
        }
        List<TrendItemVO> trend = new ArrayList<>();
        for (YearMonth ym : monthAxis(range)) {
            Object[] row = incomeMap.get(ym);
            if (row == null) {
                trend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), 0, BigDecimal.ZERO, BigDecimal.ZERO));
            } else {
                trend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), lng(row[2]),
                        decimal(row[3]), decimal(row[4])));
            }
        }
        result.put("incomeTrend", trend);

        result.put("note", "收入按「归还时间」归属，只统计已归还单据；"
                + "收取押金按「起租时间」、退还押金按「归还时间」；当前在手押金为时点值。已取消的租借不计入。");
        result.put("range", rangeInfo(range));
        return result;
    }

    // ==================================================================
    // 四、维修成本与故障分析
    // ==================================================================

    /**
     * 维修成本与故障分析
     * <p>
     * 报修量与维修费用是<b>两个不同口径</b>，同一张图上分别呈现：
     * <ul>
     *   <li><b>报修量</b>统计全部状态 —— 报修量反映「送修频率」，
     *       维修中的单子也是真实发生的送修，不因未完工就不算</li>
     *   <li><b>维修费用</b>只累加已完成 —— 维修中尚未定价、判定报废通常无费用，
     *       计入会低估真实成本</li>
     * </ul>
     * 按<b>报修日期</b>而非完工日期归属月份：成本分析关心「什么时候送修的」，
     * 用完工日期会把跨月维修算到下个月，让当月成本忽高忽低。
     */
    public Map<String, Object> repairAnalysis(DateRange range) {
        Map<String, Object> result = new LinkedHashMap<>();

        // ---- 月度报修量与费用 ----
        Map<YearMonth, Object[]> monthly = new HashMap<>();
        for (Object[] row : repairRepository.sumMonthlyBetween(range.startDate(), range.endDate())) {
            monthly.put(YearMonth.of(intg(row[0]), intg(row[1])), row);
        }
        List<TrendItemVO> trend = new ArrayList<>();
        for (YearMonth ym : monthAxis(range)) {
            Object[] row = monthly.get(ym);
            if (row == null) {
                trend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), 0, BigDecimal.ZERO, BigDecimal.ZERO));
            } else {
                trend.add(TrendItemVO.of(ym.getYear(), ym.getMonthValue(), lng(row[2]),
                        decimal(row[3]), BigDecimal.ZERO));
            }
        }
        result.put("repairTrend", trend);

        // ---- 故障类型分布 ----
        List<RankItemVO> faultRank = new ArrayList<>();
        for (Object[] row : repairRepository.countGroupByFaultTypeBetween(range.startDate(), range.endDate())) {
            faultRank.add(RankItemVO.of(
                    row[0] == null ? "" : String.valueOf(row[0]),
                    row[0] == null ? "未填写" : String.valueOf(row[0]),
                    lng(row[1]), decimal(row[2])));
        }
        result.put("faultTypes", topN(faultRank));

        // ---- 高频故障车（该不该报废的关键依据）----
        List<Object[]> bikeRows = repairRepository.countGroupByBikeBetween(range.startDate(), range.endDate());
        List<Long> bikeIds = new ArrayList<>();
        for (Object[] row : bikeRows) {
            if (row[0] != null) {
                bikeIds.add(((Number) row[0]).longValue());
            }
        }
        Map<Long, String> bikeNos = new HashMap<>();
        for (Bike b : bikeRepository.findAllById(bikeIds)) {
            bikeNos.put(b.getId(), b.getBikeNo());
        }
        List<RankItemVO> bikeRank = new ArrayList<>();
        for (Object[] row : bikeRows) {
            if (row[0] == null) {
                continue;
            }
            Long bikeId = ((Number) row[0]).longValue();
            bikeRank.add(RankItemVO.of(String.valueOf(bikeId),
                    bikeNos.getOrDefault(bikeId, "已删除车辆"),
                    lng(row[1]), decimal(row[2])));
        }
        result.put("hotFaultBikes", topN(bikeRank));

        // ---- 汇总 ----
        long repairCount = repairRepository.countBetween(range.startDate(), range.endDate());
        BigDecimal repairCost = money(decimal(repairRepository.sumCostBetween(range.startDate(), range.endDate())));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("repairCount", repairCount);
        summary.put("repairCost", repairCost);
        summary.put("avgCost", repairCount > 0
                ? repairCost.divide(BigDecimal.valueOf(repairCount), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO);
        result.put("summary", summary);

        result.put("note", "按「报修日期」归属月份；报修量统计全部状态，维修费用只累加已完成单据。");
        result.put("range", rangeInfo(range));
        return result;
    }

    // ==================================================================
    // 私有辅助
    // ==================================================================

    /**
     * 生成月份轴：区间内每一个月都要有点，没有数据的月份补 0
     * <p>
     * 不补零的话，前端折线图会把「2 月有数据、5 月有数据」直接连起来，
     * 视觉上抹掉了中间三个月的空白，让人误以为一直是这个水平。
     */
    private List<YearMonth> monthAxis(DateRange range) {
        List<YearMonth> axis = new ArrayList<>();
        YearMonth cursor = YearMonth.from(range.startDate());
        YearMonth last = YearMonth.from(range.endDate());
        while (!cursor.isAfter(last)) {
            axis.add(cursor);
            cursor = cursor.plusMonths(1);
        }
        return axis;
    }

    private Map<String, Object> rangeInfo(DateRange range) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("startDate", range.startDate().toString());
        m.put("endDate", range.endDate().toString());
        return m;
    }

    private List<RankItemVO> topN(List<RankItemVO> items) {
        return items.size() <= TOP_N ? items : new ArrayList<>(items.subList(0, TOP_N));
    }

    /** 取安全数值：null → 0 */
    private static long nullSafe(Long value) {
        return value == null ? 0L : value;
    }

    private static long lng(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }

    private static int intg(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        if (value instanceof BigDecimal bd) {
            return bd;
        }
        return new BigDecimal(value.toString());
    }

    private BigDecimal money(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 计算两个时刻之间的整小时数（向上取整）
     * <p>
     * 与租借模块的计费口径保持一致：租借记录里的 rent_hours 存的就是
     * 「向上取整后的计费小时」，在租中的单子若用向下取整去估算，
     * 同一辆车在分子里会忽多忽少，利用率随之抖动。
     */
    private long ceilHours(LocalDateTime from, LocalDateTime to) {
        if (from == null || to == null || to.isBefore(from)) {
            return 0L;
        }
        long seconds = Duration.between(from, to).getSeconds();
        if (seconds <= 0) {
            return 0L;
        }
        return (seconds + 3599) / 3600;
    }
}
