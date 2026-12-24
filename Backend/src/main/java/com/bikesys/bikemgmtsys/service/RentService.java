package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.RentDTO;
import com.bikesys.bikemgmtsys.dto.RentPreviewDTO;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.Member;
import com.bikesys.bikemgmtsys.entity.RentRecord;
import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.MemberRepository;
import com.bikesys.bikemgmtsys.repository.RentRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 租借业务服务
 * <p>
 * <b>本类是「租借 / 归还」模块的唯一计费入口。</b>
 * 费率一律从 system_config 实时读取（见 SystemConfigService），不在此处硬编码，
 * 因此管理员在设置页调价后，下一笔租借即按新价计费，无需重启。
 * <p>
 * <b>计费口径（已与用户确认）：</b>
 * <ol>
 *   <li><b>按小时向上取整</b>：租 0.5 小时按 1 小时计，租 1.1 小时按 2 小时计。
 *       规则简单、会员容易理解，也是租车行业通行做法。</li>
 *   <li><b>押金全额退还模式</b>：押金是「本次租借的担保金」，租借时收取并计入会员押金余额，
 *       归还时<b>全额释放</b>（从会员余额中扣回），逾期费从退款中抵扣。
 *       因此会员押金余额在归还后回到租借前的水平，不会累积占用会员资金。</li>
 *   <li><b>逾期宽限</b>：逾期不超过 grace 分钟不计逾期费（避免迟到 3 分钟就罚款）。</li>
 * </ol>
 * <p>
 * <b>押金不足以抵扣逾期费时</b>：全额退还模式下退款为 0，差额由会员另行补缴，
 * 该差额通过 {@link RentPreviewDTO#getExtraPayable()} 告知前台，本模块不负责收款。
 */
@Service
public class RentService {

    // ==================================================================
    // 一、常量与校验上限
    // ==================================================================

    /** 状态中文名：Map.of 不保证遍历顺序，但此处仅用于单项查名，无需稳定顺序 */
    private static final Map<Integer, String> STATUS_NAMES = Map.of(
            RentRecord.STATUS_RENTING, "租借中",
            RentRecord.STATUS_RETURNED, "已归还",
            RentRecord.STATUS_CANCELED, "已取消"
    );

    /** 状态码展示顺序（前端下拉需要稳定顺序） */
    private static final List<Integer> STATUS_CODES =
            List.of(RentRecord.STATUS_RENTING, RentRecord.STATUS_RETURNED, RentRecord.STATUS_CANCELED);

    /** 车辆状态：0=空闲可租 1=已租出 2=维修中 3=已报废（与 BikeService 保持一致） */
    private static final int BIKE_STATUS_AVAILABLE = 0;
    private static final int BIKE_STATUS_RENTED = 1;

    /** 分页参数上限：防止前端传入过大 size 拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 单号日期格式：J + yyyyMMdd + 3 位序号 */
    private static final DateTimeFormatter NO_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 单号生成重试上限（每日 999 单） */
    private static final int MAX_NO_RETRY = 999;

    /** 租借时长下限（小时）：不允许 0 小时这种「开来玩玩」的即时归还 */
    private static final int MIN_RENT_HOURS = 1;

    /** 备注与减免原因长度上限 */
    private static final int MAX_REMARK_LENGTH = 255;
    private static final int MAX_WAIVE_REASON_LENGTH = 255;

    // ---- 配置兜底值（配置缺失时使用，与 SystemConfigInitializer 的出厂值一致） ----

    private static final BigDecimal DEFAULT_PRICE_PER_HOUR = new BigDecimal("3.00");
    private static final BigDecimal DEFAULT_DEPOSIT = new BigDecimal("100.00");
    private static final BigDecimal DEFAULT_OVERDUE_RATE = new BigDecimal("5.00");
    private static final int DEFAULT_OVERDUE_GRACE_MINUTES = 10;
    private static final int DEFAULT_MAX_HOURS = 72;

    private final RentRepository rentRepository;
    private final MemberRepository memberRepository;
    private final BikeRepository bikeRepository;
    private final MemberService memberService;
    private final BikeService bikeService;
    private final BikeTypeService bikeTypeService;
    private final SystemConfigService configService;
    private final DeviceService deviceService;

    public RentService(RentRepository rentRepository,
                       MemberRepository memberRepository,
                       BikeRepository bikeRepository,
                       MemberService memberService,
                       BikeService bikeService,
                       BikeTypeService bikeTypeService,
                       SystemConfigService configService,
                       DeviceService deviceService) {
        this.rentRepository = rentRepository;
        this.memberRepository = memberRepository;
        this.bikeRepository = bikeRepository;
        this.memberService = memberService;
        this.bikeService = bikeService;
        this.bikeTypeService = bikeTypeService;
        this.configService = configService;
        this.deviceService = deviceService;
    }

    // ==================================================================
    // 二、计费核心（本模块最重要的部分）
    // ==================================================================

    /**
     * 租金单价（元/小时），实时读配置
     */
    private BigDecimal pricePerHour() {
        return configService.getDecimal(SystemConfig.KEY_RENT_PRICE_PER_HOUR, DEFAULT_PRICE_PER_HOUR);
    }

    /**
     * 押金标准（元），实时读配置
     */
    private BigDecimal depositStandard() {
        return configService.getDecimal(SystemConfig.KEY_RENT_DEPOSIT, DEFAULT_DEPOSIT);
    }

    /**
     * 逾期费率（元/小时），实时读配置
     */
    private BigDecimal overdueRate() {
        return configService.getDecimal(SystemConfig.KEY_RENT_OVERDUE_RATE, DEFAULT_OVERDUE_RATE);
    }

    /**
     * 逾期宽限（分钟），实时读配置
     */
    private int overdueGraceMinutes() {
        return configService.getInt(SystemConfig.KEY_RENT_OVERDUE_GRACE, DEFAULT_OVERDUE_GRACE_MINUTES);
    }

    /**
     * 单次最长租借时长（小时），实时读配置
     */
    private int maxRentHours() {
        return configService.getInt(SystemConfig.KEY_RENT_MAX_HOURS, DEFAULT_MAX_HOURS);
    }

    /**
     * 时长向上取整为小时。
     * <p>
     * 这是「按小时向上取整」计费口径的唯一实现处。
     * 用 {@link Duration#toMinutes()} 而非 toHours()：后者会向下取整，
     * 导致「租 70 分钟」被算成 1 小时（正确应为 2 小时），这也是必须自己取整的原因。
     *
     * @param from 起始时间
     * @param to   结束时间
     * @return 小时数（向上取整，最小 0）
     */
    private int ceilHours(LocalDateTime from, LocalDateTime to) {
        if (from == null || to == null || !to.isAfter(from)) {
            return 0;
        }
        Duration duration = Duration.between(from, to);
        long seconds = duration.getSeconds();
        // 先折算到分钟，秒级余数一律进位：
        // 秒级差异不应被抹成 0 而产生「免费租借」
        long minutes = seconds / 60;
        if (seconds % 60 != 0) {
            minutes += 1;
        }
        // 再由分钟向上取整到小时
        return (int) ((minutes + 59) / 60);
    }

    /**
     * 金额标准化：保留 2 位小数，四舍五入
     * <p>
     * 统一用 HALF_UP（四舍五入）而非银行家舍入：金额场景下用户预期就是四舍五入。
     *
     * @param amount 原始金额
     * @return 保留 2 位小数的金额
     */
    private BigDecimal money(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 计算某个时刻的结算预览
     * <p>
     * 租借中与已归还共用本方法（已归还传 settled=true，用实际归还时间与已记录的费用），
     * 保证「归还前看到的数」与「归还后入账的数」出自同一套算法 ——
     * 否则前台照着预览金额收款、后端却算出不同金额，是最难解释的投诉。
     *
     * @param record  租借记录
     * @param at      计算基准时刻（租借中=当前时间；已归还=实际归还时间）
     * @return 结算预览
     */
    private RentPreviewDTO buildPreview(RentRecord record, LocalDateTime at) {
        LocalDateTime rentTime = record.getRentTime();
        LocalDateTime dueTime = record.getDueTime();

        int elapsedHours = ceilHours(rentTime, at);
        BigDecimal rentFee = money(pricePerHour().multiply(BigDecimal.valueOf(elapsedHours)));

        // ---- 逾期判定与计费 ----
        boolean overdue = at.isAfter(dueTime);
        long overdueMinutes = overdue ? Duration.between(dueTime, at).toMinutes() : 0L;
        int grace = overdueGraceMinutes();
        boolean withinGrace = overdue && overdueMinutes <= grace;

        int overdueHours = 0;
        if (overdue && !withinGrace) {
            // 逾期时长扣除宽限期后再向上取整：宽限期是「免罚时间」，
            // 而非「整体后移应还时间」，这样 10 分钟宽限对 1 小时逾期减免最多
            overdueHours = ceilHours(dueTime, at.minusMinutes(grace));
        }
        BigDecimal overdueFee = money(overdueRate().multiply(BigDecimal.valueOf(overdueHours)));

        // ---- 押金退款 ----
        BigDecimal deposit = record.getDeposit() == null ? BigDecimal.ZERO : record.getDeposit();
        BigDecimal refund = deposit.subtract(overdueFee);
        if (refund.signum() < 0) {
            refund = BigDecimal.ZERO;   // 押金不足抵扣，退款为 0，差额另行补缴
        }

        return RentPreviewDTO.of(elapsedHours, overdue, overdueMinutes, overdueHours,
                withinGrace, rentFee, overdueFee, deposit, money(refund));
    }

    // ==================================================================
    // 三、租借
    // ==================================================================

    /**
     * 办理租借
     * <p>
     * 全流程在一个事务内完成，任一环节失败则整体回滚 ——
     * 尤其重要的是「收了押金但车没租出去」这类半成品状态绝不能落库。
     *
     * @param form 租借表单：memberId、bikeId、hours（租借时长）、remark
     * @return 新建的租借记录
     */
    @Transactional
    public RentDTO rent(RentRecord form) {
        if (form == null || form.getMemberId() == null) {
            throw new BizException("请选择租借会员");
        }
        if (form.getBikeId() == null) {
            throw new BizException("请选择租借车辆");
        }

        // ① 会员校验：必须存在且为「正常」状态
        Member member = memberService.requireMember(form.getMemberId());
        if (!Objects.equals(member.getStatus(), Member.STATUS_NORMAL)) {
            throw new BizException("该会员已被停用，无法办理租借");
        }

        // ② 车辆校验：必须存在且为空闲可租
        Bike bike = requireBike(form.getBikeId());
        if (!Objects.equals(bike.getStatus(), BIKE_STATUS_AVAILABLE)) {
            throw new BizException(String.format("该车辆当前为「%s」，无法租借",
                    bikeStatusName(bike.getStatus())));
        }

        // ③ 双重防线：车辆状态可能被人工改错，但租借记录是账目证据
        if (rentRepository.existsByBikeIdAndStatus(bike.getId(), RentRecord.STATUS_RENTING)) {
            throw new BizException("该车辆已有进行中的租借记录，请先归还后再办理");
        }

        // ③.5 物联网离线校验（受 iot.offline.block.rent 开关控制，默认关闭）
        //     <b>为什么默认关闭</b>：打开后设备故障或未装设备会直接阻断业务，
        //     上线初期应先用默认值（不阻断）验证设备上报的可靠性。
        //     <b>为什么需要这个开关</b>：一辆被骑走却断网的车，如果因为「离线」被视为
        //     可用，就可能被重复租出 —— 这是 IoT 接入引入的新风险，而乐观锁只能防并发、
        //     防不了「数据判断错了」。
        //     注意：判定逻辑在 DeviceService 内，本处不修改任何数据。
        String iotRejectReason = deviceService.checkRentableByIot(bike);
        if (StringUtils.hasText(iotRejectReason)) {
            throw new BizException(iotRejectReason);
        }

        // ④ 时长校验
        int hours = form.getRentHours() == null ? MIN_RENT_HOURS : form.getRentHours();
        if (hours < MIN_RENT_HOURS) {
            throw new BizException("租借时长至少为 " + MIN_RENT_HOURS + " 小时");
        }
        int maxHours = maxRentHours();
        if (hours > maxHours) {
            throw new BizException(String.format("单次租借时长不能超过 %d 小时（当前设置），可办理续租", maxHours));
        }

        // ⑤ 先抢占车辆：空闲可租 → 已租出
        //    <b>为什么把这一步提到最前</b>：车辆状态是租借与维修两个模块争抢的排他资源，
        //    抢占成功才意味着「这笔租借真的成立了」。changeStatus 内部用 saveAndFlush 立即
        //    刷库并触发乐观锁，并发下的输家（读到的版本已过期）会在此直接抛异常，
        //    整个事务回滚 —— 不会产生第二张单、更不会重复收押金。
        //    若先落账再抢车，输家会多写一条租借记录（虽然最终也会回滚），
        //    且异常发生点离根因（车已被别人租走）更远，排查成本更高。
        //    同时它能顺带把「单车单租」在并发下也锁死：
        //    后面 ③ 的 existsByBikeIdAndStatus 查重是「先查后插」，存在时间窗，
        //    乐观锁才是真正兜底的那道防线。
        bikeService.changeStatus(bike.getId(), BIKE_STATUS_RENTED);

        // ⑥ 生成记录：费率在此时冻结进记录，之后调价不影响已开单据
        LocalDateTime now = LocalDateTime.now();
        BigDecimal deposit = depositStandard();

        RentRecord record = new RentRecord();
        record.setRentNo(generateRentNo(now.toLocalDate()));
        record.setMemberId(member.getId());
        record.setBikeId(bike.getId());
        record.setRentTime(now);
        record.setDueTime(now.plusHours(hours));
        record.setDeposit(money(deposit));
        record.setExtendCount(0);
        record.setStatus(RentRecord.STATUS_RENTING);
        record.setRemark(truncate(form.getRemark(), MAX_REMARK_LENGTH, "备注"));

        RentRecord saved = rentRepository.save(record);

        // ⑦ 收取押金：计入会员押金余额（增量语义，可并发累加）
        memberService.adjustDeposit(member, money(deposit));

        // 车辆实体的 status 已在 ⑤ 落库，这里回填到内存对象只为让返回的 DTO
        // 显示「已租出」（否则会带回抢车前的旧值）
        bike.setStatus(BIKE_STATUS_RENTED);

        return toDTO(saved, member, bike);
    }

    // ==================================================================
    // 四、归还
    // ==================================================================

    /**
     * 归还结算
     * <p>
     * 结算顺序很关键：<b>先算清金额、再落库、最后改状态与账目</b>。
     * 若先改车辆状态再算钱，一旦算钱抛异常，车辆已经释放但记录仍显示在租借中，
     * 会出现「车能租、记录显示被占」的矛盾状态。
     *
     * @param id          租借记录ID
     * @param waiveAmount 人工减免的逾期费金额（可为 null 表示不减免）
     * @param waiveReason 减免原因（有减免时必填）
     * @param remark      归还备注
     * @return 结算后的租借记录
     */
    @Transactional
    public RentDTO returnBike(Long id, BigDecimal waiveAmount, String waiveReason, String remark) {
        // 加行锁读取：并发重复点击「确认归还」时，后者会在此排队，
        // 拿到锁后读到的已是「已归还」，被 requireRenting 拦下，
        // 从而避免租金/逾期费重复入账、押金重复退还
        RentRecord record = requireRentForUpdate(id);
        requireRenting(record, "归还");

        Member member = memberService.requireMember(record.getMemberId());
        Bike bike = requireBike(record.getBikeId());

        LocalDateTime now = LocalDateTime.now();

        // ① 按同一套算法算出应缴费用
        RentPreviewDTO preview = buildPreview(record, now);
        BigDecimal originalFee = preview.getOverdueFee();

        // ② 处理人工减免（若有）
        BigDecimal actualFee = originalFee;
        String reason = null;
        if (waiveAmount != null && waiveAmount.signum() > 0) {
            if (waiveAmount.compareTo(originalFee) > 0) {
                throw new BizException(String.format(
                        "减免金额（%s 元）不能大于逾期费（%s 元）", waiveAmount, originalFee));
            }
            actualFee = money(originalFee.subtract(waiveAmount));
            reason = requireWaiveReason(waiveReason);
        }

        BigDecimal deposit = record.getDeposit() == null ? BigDecimal.ZERO : record.getDeposit();
        BigDecimal refund = deposit.subtract(actualFee);
        if (refund.signum() < 0) {
            refund = BigDecimal.ZERO;
        }

        // ③ 落库结算结果
        record.setReturnTime(now);
        record.setRentHours(preview.getElapsedHours());
        record.setRentFee(preview.getRentFee());
        record.setOriginalOverdueFee(originalFee);
        record.setOverdueFee(actualFee);
        record.setWaiveReason(reason);
        record.setRefundDeposit(money(refund));
        record.setStatus(RentRecord.STATUS_RETURNED);
        if (StringUtils.hasText(remark)) {
            record.setRemark(truncate(remark, MAX_REMARK_LENGTH, "备注"));
        }
        RentRecord saved = rentRepository.save(record);

        // ④ 释放押金：全额退还模式下，归还即把押金从会员余额中扣回
        memberService.adjustDeposit(member, deposit.negate());

        // ⑤ 累加营业收入：租金 + 逾期费，并重新评定会员等级
        BigDecimal income = money(preview.getRentFee().add(actualFee));
        memberService.accumulateSpent(member, income);

        // ⑥ 释放车辆：已租出 → 空闲可租
        bikeService.changeStatus(bike.getId(), BIKE_STATUS_AVAILABLE);

        return toDTO(saved, member, bike);
    }

    // ==================================================================
    // 五、续租
    // ==================================================================

    /**
     * 续租：延长应还时间
     * <p>
     * 校验的是「总时长」（从起租到新应还时间）不超过限额，
     * 而不是「本次延长的小时数」—— 否则反复续租可无限期占用车辆，
     * 让最长时长限制形同虚设。
     *
     * @param id    租借记录ID
     * @param hours 延长的小时数
     * @return 续租后的租借记录
     */
    @Transactional
    public RentDTO extend(Long id, Integer hours) {
        RentRecord record = requireRentForUpdate(id);
        requireRenting(record, "续租");

        if (hours == null || hours < 1) {
            throw new BizException("续租时长至少为 1 小时");
        }

        LocalDateTime newDueTime = record.getDueTime().plusHours(hours);
        int totalHours = ceilHours(record.getRentTime(), newDueTime);
        int maxHours = maxRentHours();
        if (totalHours > maxHours) {
            throw new BizException(String.format(
                    "续租后总时长将达 %d 小时，超过单次最长租借时长 %d 小时（当前设置）",
                    totalHours, maxHours));
        }

        record.setDueTime(newDueTime);
        record.setExtendCount((record.getExtendCount() == null ? 0 : record.getExtendCount()) + 1);
        RentRecord saved = rentRepository.save(record);

        return toDTO(saved, memberService.requireMember(record.getMemberId()),
                requireBike(record.getBikeId()));
    }

    // ==================================================================
    // 六、取消
    // ==================================================================

    /**
     * 取消租借
     * <p>
     * 用于「开单时选错车」或「会员临时不租了」。不产生任何费用，押金全额退还。
     * <p>
     * 为什么记录不直接删除而是标记为「已取消」：
     * 单号是连续编号的，删除会在编号序列中留下空洞，
     * 审计时无法区分「缺失的单号」是删除了还是从未使用过。
     *
     * @param id     租借记录ID
     * @param reason 取消原因
     * @return 取消后的租借记录
     */
    @Transactional
    public RentDTO cancel(Long id, String reason) {
        RentRecord record = requireRentForUpdate(id);
        requireRenting(record, "取消");

        Member member = memberService.requireMember(record.getMemberId());
        Bike bike = requireBike(record.getBikeId());

        BigDecimal deposit = record.getDeposit() == null ? BigDecimal.ZERO : record.getDeposit();

        record.setStatus(RentRecord.STATUS_CANCELED);
        record.setReturnTime(LocalDateTime.now());
        // 取消不产生费用，三费均明确置零（而非留 null），
        // 使统计报表的「已取消」记录有确定数值可读
        record.setRentFee(BigDecimal.ZERO);
        record.setOriginalOverdueFee(BigDecimal.ZERO);
        record.setOverdueFee(BigDecimal.ZERO);
        record.setRefundDeposit(money(deposit));
        record.setWaiveReason(truncate(reason, MAX_WAIVE_REASON_LENGTH, "取消原因"));
        RentRecord saved = rentRepository.save(record);

        // 退还押金并释放车辆
        memberService.adjustDeposit(member, deposit.negate());
        bikeService.changeStatus(bike.getId(), BIKE_STATUS_AVAILABLE);

        return toDTO(saved, member, bike);
    }

    // ==================================================================
    // 七、查 —— 列表 / 详情 / 在借清单 / 结算预览
    // ==================================================================

    /**
     * 租借记录分页 + 多条件组合查询
     *
     * @param page       页码，从 1 开始（小于 1 时按 1 处理）
     * @param size       每页条数（小于 1 按 10，超过 100 按 100）
     * @param rentNo     租借单号，模糊匹配
     * @param memberName 会员姓名，模糊匹配（跨表：先解析出会员ID集合）
     * @param bikeNo     车辆编号，模糊匹配（跨表：先解析出车辆ID集合）
     * @param status     租借状态，精确匹配
     * @param overdueOnly 是否只看逾期中的记录
     * @return 分页结果（元素为含会员与车辆信息的 RentDTO）
     */
    public PageResult<RentDTO> pageRents(Integer page, Integer size, String rentNo,
                                         String memberName, String bikeNo, Integer status,
                                         Boolean overdueOnly) {
        int pageNo = (page == null || page < 1) ? 1 : page;
        int pageSize = (size == null || size < 1) ? 10 : Math.min(size, MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(pageNo - 1, pageSize, Sort.by(Sort.Direction.DESC, "id"));

        // 跨表过滤：姓名/编号在别的表上，先解析出ID集合；无匹配则直接返回空页，
        // 避免拼出非法的 `in ()` 条件。
        // 注意这里刻意用 ``Containing`` 让数据库做 LIKE 过滤，
        // 而不是 findAll() 拉全表到内存再筛 —— 后者在会员/车辆上千条后，
        // 每翻一页都要全表加载，是最容易被忽视的性能陷阱。
        Set<Long> memberIds = null;
        if (StringUtils.hasText(memberName)) {
            String keyword = memberName.trim();
            memberIds = memberRepository.findByNameContaining(keyword).stream()
                    .map(Member::getId)
                    .collect(Collectors.toSet());
            if (memberIds.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
        }

        Set<Long> bikeIds = null;
        if (StringUtils.hasText(bikeNo)) {
            String keyword = bikeNo.trim();
            bikeIds = bikeRepository.findByBikeNoContaining(keyword).stream()
                    .map(Bike::getId)
                    .collect(Collectors.toSet());
            if (bikeIds.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
        }

        Page<RentRecord> result = rentRepository.findAll(
                buildSpec(rentNo, memberIds, bikeIds, status, overdueOnly), pageable);

        // 一次性装配整页涉及的会员与车辆，避免逐条查询造成 N+1
        List<RentDTO> dtoList = toDTOBatch(result.getContent());
        PageResult<RentDTO> pageResult = new PageResult<>();
        pageResult.setList(dtoList);
        pageResult.setTotal(result.getTotalElements());
        pageResult.setPage(result.getNumber() + 1);
        pageResult.setSize(result.getSize());
        pageResult.setPages(result.getTotalPages());
        return pageResult;
    }

    /**
     * 租借记录详情
     *
     * @param id 租借记录ID
     * @return 租借记录详情
     */
    public RentDTO getRentById(Long id) {
        return toDTOSingle(requireRent(id));
    }

    /**
     * 在借清单（归还管理页数据源）
     * <p>
     * 按应还时间升序，使逾期的排在最前，便于前台优先催还。
     *
     * @return 全部「租借中」的记录
     */
    public List<RentDTO> listRenting() {
        List<RentRecord> records = rentRepository.findByStatusOrderByDueTimeAsc(RentRecord.STATUS_RENTING);
        return toDTOBatch(records);
    }

    /**
     * 某会员的租借履历
     *
     * @param memberId 会员ID
     * @return 该会员的租借记录，按 id 倒序
     */
    public List<RentDTO> listByMember(Long memberId) {
        return toDTOBatch(rentRepository.findByMemberIdOrderByIdDesc(memberId));
    }

    /**
     * 某辆车的租借履历
     *
     * @param bikeId 车辆ID
     * @return 该车的租借记录，按 id 倒序
     */
    public List<RentDTO> listByBike(Long bikeId) {
        return toDTOBatch(rentRepository.findByBikeIdOrderByIdDesc(bikeId));
    }

    /**
     * 结算预览：现在归还应收多少钱
     * <p>
     * 归还对话框用它实时展示金额，让前台在确认前就能告知会员需付多少，
     * 因为算法与真正的归还结算完全一致（同一个 buildPreview），预览值即最终值。
     *
     * @param id 租借记录ID
     * @return 结算预览
     */
    public RentPreviewDTO previewReturn(Long id) {
        RentRecord record = requireRent(id);
        if (!record.isRenting()) {
            throw new BizException(String.format("该记录当前为「%s」，无法结算", statusName(record.getStatus())));
        }
        return buildPreview(record, LocalDateTime.now());
    }

    // ==================================================================
    // 八、统计与字典
    // ==================================================================

    /**
     * 租借概览统计（工作台与统计报表共用）
     *
     * @return 含在借数、逾期数、今日租借、累计收入等指标
     */
    public Map<String, Object> stats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("renting", rentRepository.countByStatus(RentRecord.STATUS_RENTING));
        stats.put("overdue", rentRepository.countOverdue(RentRecord.STATUS_RENTING, LocalDateTime.now()));
        stats.put("returned", rentRepository.countByStatus(RentRecord.STATUS_RETURNED));
        stats.put("canceled", rentRepository.countByStatus(RentRecord.STATUS_CANCELED));
        stats.put("total", rentRepository.count());

        BigDecimal rentIncome = rentRepository.sumRentFee(RentRecord.STATUS_RETURNED);
        BigDecimal overdueIncome = rentRepository.sumOverdueFee(RentRecord.STATUS_RETURNED);
        stats.put("rentIncome", money(rentIncome));
        stats.put("overdueIncome", money(overdueIncome));
        stats.put("totalIncome", money(rentIncome.add(overdueIncome)));
        // 在借押金是「随时可能退还的负债」，与已实现收入性质不同，故单独给出
        stats.put("depositHeld", money(rentRepository.sumDepositByStatus(RentRecord.STATUS_RENTING)));
        stats.put("depositCollected", money(rentRepository.sumDepositCollected()));
        stats.put("waivedOverdue", money(rentRepository.sumWaivedOverdueFee()));

        // 当前生效的费率，便于前台在页面上展示「按 X 元/小时计费」
        stats.put("pricePerHour", money(pricePerHour()));
        stats.put("depositStandard", money(depositStandard()));
        stats.put("overdueRate", money(overdueRate()));
        stats.put("overdueGraceMinutes", overdueGraceMinutes());
        stats.put("maxRentHours", maxRentHours());
        return stats;
    }

    /**
     * 状态字典
     *
     * @return [{status, statusName}]，顺序固定
     */
    public List<Map<String, Object>> listStatusOptions() {
        List<Map<String, Object>> options = new ArrayList<>();
        for (Integer code : STATUS_CODES) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("status", code);
            item.put("statusName", statusName(code));
            options.add(item);
        }
        return options;
    }

    // ==================================================================
    // 九、内部工具
    // ==================================================================

    /**
     * 取租借记录，不存在则 404
     */
    private RentRecord requireRent(Long id) {
        return rentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("租借记录不存在或已被删除"));
    }

    /**
     * 取租借记录并加行锁（结算类操作的唯一入口）
     * <p>
     * 归还 / 续租 / 取消都会改变账户金额与车辆占用状态，
     * 因此必须先锁住该行再读，否则并发下会重复结算。
     *
     * @param id 租借记录ID
     * @return 已加锁的租借记录
     */
    private RentRecord requireRentForUpdate(Long id) {
        if (id == null) {
            throw new BizException("租借记录ID不能为空");
        }
        return rentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> BizException.notFound("租借记录不存在或已被删除"));
    }

    /**
     * 取车辆，不存在则 404
     */
    private Bike requireBike(Long id) {
        return bikeRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("车辆不存在或已被删除"));
    }

    /**
     * 校验记录处于「租借中」
     * 已归还/已取消是历史留档，不允许再归还、续租或取消。
     *
     * @param record 租借记录
     * @param action 操作名（归还/续租/取消），用于拼提示语
     */
    private void requireRenting(RentRecord record, String action) {
        if (!record.isRenting()) {
            throw new BizException(String.format("该记录当前为「%s」，不允许%s",
                    statusName(record.getStatus()), action));
        }
    }

    /**
     * 减免原因必填校验
     * 减免是「少收钱」的操作，没有原因就无法审计。
     */
    private String requireWaiveReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            throw new BizException("减免逾期费时必须填写减免原因");
        }
        return truncate(reason, MAX_WAIVE_REASON_LENGTH, "减免原因");
    }

    /**
     * 生成租借单号：J + yyyyMMdd + 3 位当日序号
     * <p>
     * 前缀用 J（借）以区别于维修单的 R（Repair）。
     */
    private String generateRentNo(LocalDate date) {
        String prefix = "J" + date.format(NO_DATE_FORMAT);
        for (int seq = 1; seq <= MAX_NO_RETRY; seq++) {
            String candidate = prefix + String.format("%03d", seq);
            if (!rentRepository.existsByRentNo(candidate)) {
                return candidate;
            }
        }
        throw new BizException("当日租借单号已达上限，请联系管理员");
    }

    /**
     * 文本截断并做长度校验
     * 超长不静默截断而是报错，避免用户以为已保存完整内容
     */
    private String truncate(String value, int maxLength, String fieldName) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(fieldName + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /**
     * 状态码转中文名
     */
    private String statusName(Integer status) {
        if (status == null) {
            return "未知";
        }
        return STATUS_NAMES.getOrDefault(status, "未知状态(" + status + ")");
    }

    /**
     * 车辆状态码转中文名（租借时的提示语需要）
     */
    private String bikeStatusName(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "空闲可租";
            case 1 -> "已租出";
            case 2 -> "维修中";
            case 3 -> "已报废";
            default -> "未知状态(" + status + ")";
        };
    }

    /**
     * 构造空分页结果（跨表过滤无匹配时使用）
     */
    private PageResult<RentDTO> emptyPage(int pageNo, int pageSize) {
        PageResult<RentDTO> result = new PageResult<>();
        result.setList(List.of());
        result.setTotal(0L);
        result.setPage(pageNo);
        result.setSize(pageSize);
        result.setPages(0);
        return result;
    }

    /**
     * 动态查询条件
     *
     * @param rentNo      单号模糊
     * @param memberIds   会员ID集合（为 null 表示不按会员过滤）
     * @param bikeIds     车辆ID集合（为 null 表示不按车辆过滤）
     * @param status      状态精确
     * @param overdueOnly 是否只看逾期
     */
    private Specification<RentRecord> buildSpec(String rentNo, Set<Long> memberIds,
                                               Set<Long> bikeIds, Integer status,
                                               Boolean overdueOnly) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(rentNo)) {
                predicates.add(cb.like(root.get("rentNo"), "%" + rentNo.trim() + "%"));
            }
            if (memberIds != null) {
                predicates.add(root.get("memberId").in(memberIds));
            }
            if (bikeIds != null) {
                predicates.add(root.get("bikeId").in(bikeIds));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (Boolean.TRUE.equals(overdueOnly)) {
                // 逾期 = 租借中 且 应还时间已过
                predicates.add(cb.equal(root.get("status"), RentRecord.STATUS_RENTING));
                predicates.add(cb.lessThan(root.get("dueTime"), LocalDateTime.now()));
            }
            return predicates.isEmpty() ? null : cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * 单条转 DTO（自行装载会员与车辆，用于详情/单条场景）
     */
    private RentDTO toDTOSingle(RentRecord record) {
        Member member = memberRepository.findById(record.getMemberId()).orElse(null);
        Bike bike = bikeRepository.findById(record.getBikeId()).orElse(null);
        return buildDTO(record, member, bike);
    }
    /**
     * 批量转 DTO（一次性查出涉及的会员与车辆，避免逐条查询造成 N+1）
     */
    private List<RentDTO> toDTOBatch(List<RentRecord> records) {
        if (records.isEmpty()) {
            return List.of();
        }
        Set<Long> memberIds = records.stream().map(RentRecord::getMemberId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> bikeIds = records.stream().map(RentRecord::getBikeId)
                .filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, Member> memberMap = new HashMap<>();
        memberRepository.findAllById(memberIds).forEach(m -> memberMap.put(m.getId(), m));

        Map<Long, Bike> bikeMap = new HashMap<>();
        bikeRepository.findAllById(bikeIds).forEach(b -> bikeMap.put(b.getId(), b));

        // 类型名称一次批量查回，避免每辆车各查一次
        Set<Long> typeIds = bikeMap.values().stream().map(Bike::getTypeId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(typeIds);

        List<RentDTO> list = new ArrayList<>(records.size());
        for (RentRecord record : records) {
            list.add(buildDTOWithMaps(record, memberMap, bikeMap, typeNameMap));
        }
        return list;
    }

    /**
     * 单条转换（会员与车辆实体已在手上，无需再查）
     * 租借/归还/续租/取消均已在同一事务内取到这两个实体，
     * 直接传入可避免重复查询。
     */
    private RentDTO toDTO(RentRecord record, Member member, Bike bike) {
        return buildDTO(record, member, bike);
    }

    private RentDTO buildDTO(RentRecord record, Member member, Bike bike) {
        Collection<Long> typeIds = (bike == null || bike.getTypeId() == null)
                ? Set.of() : Set.of(bike.getTypeId());
        return buildDTOWithMaps(record,
                member == null ? Map.of() : Map.of(member.getId(), member),
                bike == null ? Map.of() : Map.of(bike.getId(), bike),
                bikeTypeService.getTypeNameMap(typeIds));
    }

    private RentDTO buildDTOWithMaps(RentRecord record, Map<Long, Member> memberMap,
                                     Map<Long, Bike> bikeMap, Map<Long, String> typeNameMap) {
        Member member = memberMap.get(record.getMemberId());
        Bike bike = bikeMap.get(record.getBikeId());

        String memberName = member == null ? null : member.getName();
        String memberPhone = member == null ? null : member.getPhone();
        String memberLevel = member == null ? null : member.getLevel();
        String memberLevelName = member == null ? null : levelName(member.getLevel());

        String bikeNo = bike == null ? null : bike.getBikeNo();
        String brand = bike == null ? null : bike.getBrand();
        String typeName = (bike == null || bike.getTypeId() == null)
                ? null : typeNameMap.get(bike.getTypeId());

        RentDTO dto = RentDTO.of(record, statusName(record.getStatus()),
                record.getMemberId(), memberName, memberPhone, memberLevel, memberLevelName,
                bikeNo, typeName, brand);

        // 结算预览：租借中按「当前时间」推算，已归还/已取消用已结算的最终值
        if (record.isRenting()) {
            dto.setPreview(buildPreview(record, LocalDateTime.now()));
        } else {
            dto.setPreview(settledPreview(record));
        }
        return dto;
    }

    /**
     * 已归还/已取消记录的「预览」：直接用落库的最终金额，不再按时间推算
     * 否则时间流逝会让历史记录的预览金额持续变化，与已入账金额不一致。
     */
    private RentPreviewDTO settledPreview(RentRecord record) {
        BigDecimal deposit = record.getDeposit() == null ? BigDecimal.ZERO : record.getDeposit();
        BigDecimal rentFee = record.getRentFee() == null ? BigDecimal.ZERO : record.getRentFee();
        BigDecimal overdueFee = record.getOverdueFee() == null ? BigDecimal.ZERO : record.getOverdueFee();
        BigDecimal refund = record.getRefundDeposit() == null ? BigDecimal.ZERO : record.getRefundDeposit();
        return RentPreviewDTO.of(record.getRentHours(),
                overdueFee.signum() > 0, 0L, 0, false,
                rentFee, overdueFee, deposit, refund);
    }

    /**
     * 会员等级码转中文名
     */
    private String levelName(String level) {
        if (level == null) {
            return null;
        }
        return switch (level) {
            case Member.LEVEL_GOLD -> "金卡会员";
            case Member.LEVEL_SILVER -> "银卡会员";
            case Member.LEVEL_NORMAL -> "普通会员";
            default -> level;
        };
    }
}
