package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.BikeDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.RepairDTO;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.RepairRecord;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.RepairRepository;
import jakarta.persistence.criteria.Predicate;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 维修保养业务层
 * <p>
 * 对应前端「车辆管理 → 维修保养(bike/repair)」页面，负责维修单的增删改查，
 * 以及<b>维修单状态与车辆状态的联动</b>。
 * <p>
 * 联动规则（核心设计）：
 * <pre>
 *   创建维修单            → 车辆 0空闲可租 → 2维修中
 *   标记完成              → 车辆 2维修中   → 0空闲可租
 *   判定报废              → 车辆 2维修中   → 3已报废
 *   删除维修中单据(取消维修) → 车辆 2维修中   → 0空闲可租
 * </pre>
 * 所有车辆状态变更都<b>委托 {@link BikeService#changeStatus}</b>（状态流转唯一入口），
 * 绝不直接 setStatus 后 save，否则会绕过流转机的合法性校验，
 * 造出「已报废车辆被改回可租」这类脏数据。
 */
@Service
public class RepairService {

    /** 维修单状态：0=维修中（进行中） */
    private static final int STATUS_REPAIRING = 0;

    /** 维修单状态：1=已完成（终态） */
    private static final int STATUS_FINISHED = 1;

    /** 维修单状态：2=判定报废（终态） */
    private static final int STATUS_SCRAPPED = 2;

    /** 维修单状态 → 中文名，用于列表展示与提示语拼接 */
    private static final Map<Integer, String> STATUS_NAMES = Map.of(
            STATUS_REPAIRING, "维修中",
            STATUS_FINISHED, "已完成",
            STATUS_SCRAPPED, "判定报废"
    );

    /** 状态码展示顺序：Map.of 不保证遍历顺序，统计需要稳定顺序故单独声明 */
    private static final List<Integer> STATUS_CODES = List.of(STATUS_REPAIRING, STATUS_FINISHED, STATUS_SCRAPPED);

    /** 车辆状态：2=维修中（与 BikeService 保持一致） */
    private static final int BIKE_STATUS_REPAIRING = 2;

    /** 车辆状态：3=已报废 */
    private static final int BIKE_STATUS_SCRAPPED = 3;

    /** 故障/维修类型字典（前端下拉数据源，避免前端硬编码一份） */
    private static final List<String> FAULT_TYPES = List.of(
            "车胎故障", "刹车故障", "链条故障", "变速故障",
            "车架损伤", "车座/车把故障", "轮组故障", "常规保养", "其它"
    );

    /** 分页参数上限：防止前端传入过大 size 拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 维修单号日期部分格式：R + yyyyMMdd + 3位序号 */
    private static final DateTimeFormatter NO_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 单号生成的重试上限：同日并发下最多尝试 999 个序号 */
    private static final int MAX_NO_RETRY = 999;

    /** 各字段长度上限，与 repair.sql 建表脚本保持一致 */
    private static final int MAX_FAULT_TYPE_LENGTH = 50;
    private static final int MAX_DESCRIPTION_LENGTH = 500;
    private static final int MAX_REPAIRMAN_LENGTH = 50;
    private static final int MAX_REMARK_LENGTH = 255;

    private final RepairRepository repairRepository;
    private final BikeRepository bikeRepository;
    private final BikeService bikeService;
    private final BikeTypeService bikeTypeService;

    public RepairService(RepairRepository repairRepository,
                         BikeRepository bikeRepository,
                         BikeService bikeService,
                         BikeTypeService bikeTypeService) {
        this.repairRepository = repairRepository;
        this.bikeRepository = bikeRepository;
        this.bikeService = bikeService;
        this.bikeTypeService = bikeTypeService;
    }

    // ==================================================================
    // 一、增 —— 创建维修单
    // ==================================================================

    /**
     * 创建维修单，并把车辆置为「维修中」
     * <p>
     * 校验顺序：车辆存在 → 车辆状态允许送修 → 无进行中的维修单 →
     * 故障类型非空 → 送修日期非空 → 生成单号 → 保存 → 联动车辆状态。
     *
     * @param form 维修单表单（bikeId、faultType、reportDate 必填）
     * @return 新建的维修单（含车辆信息）
     */
    @Transactional
    public RepairDTO addRepair(RepairRecord form) {
        if (form == null) {
            throw new BizException("维修单数据不能为空");
        }

        // ① 车辆必须存在
        Bike bike = requireBike(form.getBikeId());

        // ② 车辆状态必须允许送修：
        //    已租出(1) 的车还在客户手上，不能直接送修；
        //    已报废(3) 是终态，维修无意义
        Integer bikeStatus = bike.getStatus();
        if (Objects.equals(bikeStatus, 1)) {
            throw new BizException("该车辆已租出，请先归还后再送修");
        }
        if (Objects.equals(bikeStatus, BIKE_STATUS_SCRAPPED)) {
            throw new BizException("该车辆已报废，无法创建维修单");
        }

        // ③ 同一辆车不允许同时存在多张进行中的维修单：
        //    否则维修完成时无法判断该把车辆状态还原成什么，且费用会重复计入
        if (repairRepository.existsByBikeIdAndStatus(bike.getId(), STATUS_REPAIRING)) {
            throw new BizException("该车辆已有进行中的维修单，请先完成或取消后再新建");
        }

        // ④ 故障类型非空 + 长度校验
        if (!StringUtils.hasText(form.getFaultType())) {
            throw new BizException("故障类型不能为空");
        }
        String faultType = form.getFaultType().trim();
        if (faultType.length() > MAX_FAULT_TYPE_LENGTH) {
            throw new BizException("故障类型不能超过 " + MAX_FAULT_TYPE_LENGTH + " 个字符");
        }

        // ⑤ 送修日期非空；未填则默认今天（前端通常会给，这里兜底）
        LocalDate reportDate = form.getReportDate() == null ? LocalDate.now() : form.getReportDate();

        // ⑥ 组装新维修单（新建一律为「维修中」，不接受前端指定状态，
        //    避免直接建出「已完成」却没有完成日期的残缺数据）
        RepairRecord record = new RepairRecord();
        record.setRepairNo(generateRepairNo(reportDate));
        record.setBikeId(bike.getId());
        record.setFaultType(faultType);
        record.setDescription(truncate(form.getDescription(), MAX_DESCRIPTION_LENGTH, "故障描述"));
        record.setReportDate(reportDate);
        record.setRepairman(truncate(form.getRepairman(), MAX_REPAIRMAN_LENGTH, "维修人"));
        record.setStatus(STATUS_REPAIRING);
        record.setRemark(truncate(form.getRemark(), MAX_REMARK_LENGTH, "备注"));

        RepairRecord saved = repairRepository.save(record);

        // ⑦ 联动车辆状态：空闲可租 → 维修中
        //    若车辆本来就是「维修中」（历史数据或人工置位）则无需流转，
        //    因为流转机不允许 2→2，强行调用会抛异常
        if (Objects.equals(bikeStatus, 0)) {
            bikeService.changeStatus(bike.getId(), BIKE_STATUS_REPAIRING);
        }

        return toDTO(saved, bike);
    }

    // ==================================================================
    // 二、改 —— 编辑 / 完成 / 报废
    // ==================================================================

    /**
     * 编辑维修单
     * 仅「维修中」的单据可编辑；已完成/判定报废是历史留档，不可篡改。
     * 注意：本方法<b>不涉及车辆状态流转</b>，只改维修单自身字段。
     *
     * @param id   维修单ID
     * @param form 新数据
     * @return 修改后的维修单
     */
    @Transactional
    public RepairDTO updateRepair(Long id, RepairRecord form) {
        if (form == null) {
            throw new BizException("修改数据不能为空");
        }
        RepairRecord record = requireRepair(id);
        requireRepairing(record, "编辑");

        // 故障类型非空校验
        if (!StringUtils.hasText(form.getFaultType())) {
            throw new BizException("故障类型不能为空");
        }
        String faultType = form.getFaultType().trim();
        if (faultType.length() > MAX_FAULT_TYPE_LENGTH) {
            throw new BizException("故障类型不能超过 " + MAX_FAULT_TYPE_LENGTH + " 个字符");
        }
        record.setFaultType(faultType);

        record.setDescription(truncate(form.getDescription(), MAX_DESCRIPTION_LENGTH, "故障描述"));
        record.setRepairman(truncate(form.getRepairman(), MAX_REPAIRMAN_LENGTH, "维修人"));
        record.setRemark(truncate(form.getRemark(), MAX_REMARK_LENGTH, "备注"));

        // 送修日期允许修正（如实际送修日与登记日不同）
        if (form.getReportDate() != null) {
            record.setReportDate(form.getReportDate());
        }

        RepairRecord saved = repairRepository.save(record);
        return toDTO(saved, requireBike(saved.getBikeId()));
    }

    /**
     * 标记维修完成，并把车辆恢复为「空闲可租」
     * <p>
     * 费用可以填 0（保修/免费保养），但不接受负数；
     * 完成日期未填则默认今天。
     *
     * @param id   维修单ID
     * @param form 含 cost（费用）、finishDate（完成日期）、repairman、remark
     * @return 完成后的维修单
     */
    @Transactional
    public RepairDTO finishRepair(Long id, RepairRecord form) {
        RepairRecord record = requireRepair(id);
        requireRepairing(record, "完成");

        // 费用：可空视为 0，但不允许负数
        BigDecimal cost = form == null ? null : form.getCost();
        if (cost == null) {
            cost = BigDecimal.ZERO;
        }
        if (cost.signum() < 0) {
            throw new BizException("维修费用不能为负数");
        }
        record.setCost(cost);

        record.setFinishDate(form != null && form.getFinishDate() != null
                ? form.getFinishDate()
                : LocalDate.now());

        if (form != null && StringUtils.hasText(form.getRepairman())) {
            record.setRepairman(truncate(form.getRepairman(), MAX_REPAIRMAN_LENGTH, "维修人"));
        }
        if (form != null && StringUtils.hasText(form.getRemark())) {
            record.setRemark(truncate(form.getRemark(), MAX_REMARK_LENGTH, "备注"));
        }

        record.setStatus(STATUS_FINISHED);
        // saveAndFlush 而非 save：让乐观锁校验（@Version）立即执行，
        // 并发结单的输家在此就收到异常并回滚，不会走到「改车辆状态」那一步
        RepairRecord saved = repairRepository.saveAndFlush(record);

        // 联动车辆状态：维修中 → 空闲可租
        Bike bike = requireBike(saved.getBikeId());
        if (Objects.equals(bike.getStatus(), BIKE_STATUS_REPAIRING)) {
            bikeService.changeStatus(bike.getId(), 0);
        }

        return toDTO(saved, bike);
    }

    /**
     * 判定报废，并把车辆置为「已报废」
     * <p>
     * 用于维修后发现无法修复的情况。车辆一旦报废即终态，
     * 后续不可再修改、删除或流转。
     *
     * @param id   维修单ID
     * @param form 含 remark（报废原因）；费用通常不计入
     * @return 报废后的维修单
     */
    @Transactional
    public RepairDTO scrapRepair(Long id, RepairRecord form) {
        RepairRecord record = requireRepair(id);
        requireRepairing(record, "判定报废");

        record.setStatus(STATUS_SCRAPPED);
        record.setFinishDate(form != null && form.getFinishDate() != null
                ? form.getFinishDate()
                : LocalDate.now());

        // 报废通常不产生维修费用，但仍允许记录评估/拆解费用
        if (form != null && form.getCost() != null) {
            if (form.getCost().signum() < 0) {
                throw new BizException("费用不能为负数");
            }
            record.setCost(form.getCost());
        }
        if (form != null && StringUtils.hasText(form.getRemark())) {
            record.setRemark(truncate(form.getRemark(), MAX_REMARK_LENGTH, "备注"));
        }

        RepairRecord saved = repairRepository.saveAndFlush(record);

        // 联动车辆状态：维修中 → 已报废
        Bike bike = requireBike(saved.getBikeId());
        if (Objects.equals(bike.getStatus(), BIKE_STATUS_REPAIRING)) {
            bikeService.changeStatus(bike.getId(), BIKE_STATUS_SCRAPPED);
        }

        return toDTO(saved, bike);
    }

    // ==================================================================
    // 三、删 —— 取消维修
    // ==================================================================

    /**
     * 删除维修单（语义上等于「取消这次维修」）
     * <p>
     * 仅「维修中」可删除：已完成/判定报废的单据是维修履历与成本依据，必须留档。
     * 删除时会解除车辆与本次维修的绑定——若车辆当前仍是「维修中」，
     * 则恢复为「空闲可租」，否则车辆会永远卡在维修中却查不到任何维修单。
     *
     * @param id 维修单ID
     */
    @Transactional
    public void deleteRepair(Long id) {
        RepairRecord record = requireRepair(id);
        requireRepairing(record, "删除");

        Long bikeId = record.getBikeId();
        repairRepository.delete(record);

        // 解除联动：车辆回到空闲可租
        if (bikeId != null) {
            bikeRepository.findById(bikeId).ifPresent(bike -> {
                if (Objects.equals(bike.getStatus(), BIKE_STATUS_REPAIRING)) {
                    bikeService.changeStatus(bikeId, 0);
                }
            });
        }
    }

    // ==================================================================
    // 四、查 —— 列表 / 详情 / 字典
    // ==================================================================

    /**
     * 维修单分页 + 多条件组合查询
     * 单号与车辆编号模糊匹配；故障类型、状态精确匹配；条件为空则该条件不参与 SQL。
     * <p>
     * 注意 bikeNo 条件：车辆编号在 bike 表上，需要先按编号查出车辆 id 集合，
     * 再用 in 条件过滤维修单。查不到任何车辆时直接返回空页，避免生成
     * 「in ()」这样的非法 SQL。
     *
     * @param page      页码，从 1 开始
     * @param size      每页条数
     * @param repairNo  维修单号，模糊匹配
     * @param bikeNo    车辆编号，模糊匹配
     * @param faultType 故障类型，精确匹配
     * @param status    维修单状态，精确匹配
     * @return 分页结果（元素为含车辆信息的 RepairDTO）
     */
    public PageResult<RepairDTO> pageRepairs(Integer page, Integer size, String repairNo,
                                             String bikeNo, String faultType, Integer status) {
        int pageNo = (page == null || page < 1) ? 1 : page;
        int pageSize = (size == null || size < 1) ? 10 : Math.min(size, MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(pageNo - 1, pageSize, Sort.by(Sort.Direction.DESC, "id"));

        // 按车辆编号过滤时先解析出车辆ID集合；无匹配车辆则直接返回空页。
        // 用 findByBikeNoContaining 交给数据库做 LIKE，而不是 findAll() 拉全表到内存再筛：
        // 后者在车队规模上去后，每翻一页都要全表加载，是典型的隐性性能瓶颈。
        Set<Long> bikeIds = null;
        if (StringUtils.hasText(bikeNo)) {
            bikeIds = bikeRepository.findByBikeNoContaining(bikeNo.trim()).stream()
                    .map(Bike::getId)
                    .collect(Collectors.toSet());
            if (bikeIds.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
        }

        Page<RepairRecord> result = repairRepository.findAll(
                buildSpec(repairNo, bikeIds, faultType, status), pageable);

        // 批量装配车辆信息（一次性查出涉及的车辆，避免逐条查询造成 N+1）
        Map<Long, Bike> bikeMap = loadBikeMap(result.getContent());
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(
                bikeMap.values().stream().map(Bike::getTypeId).filter(Objects::nonNull).collect(Collectors.toSet()));

        return PageResult.of(result, record -> toDTO(record, bikeMap.get(record.getBikeId()), typeNameMap));
    }

    /**
     * 维修单详情
     *
     * @param id 维修单ID
     * @return 维修单详情（含车辆信息）
     */
    public RepairDTO getRepairById(Long id) {
        RepairRecord record = requireRepair(id);
        return toDTO(record, requireBike(record.getBikeId()));
    }

    /**
     * 某辆车的全部维修历史（车辆详情弹窗展示维修履历用）
     *
     * @param bikeId 车辆ID
     * @return 该车的维修单列表，按 id 倒序（最新在前）
     */
    public List<RepairDTO> listByBike(Long bikeId) {
        Bike bike = requireBike(bikeId);
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(
                bike.getTypeId() == null ? Set.of() : Set.of(bike.getTypeId()));
        return repairRepository.findByBikeIdOrderByIdDesc(bikeId).stream()
                .map(record -> toDTO(record, bike, typeNameMap))
                .toList();
    }

    /**
     * 可送修车辆列表（新建维修单弹窗的「选择车辆」下拉数据源）
     * 只返回「空闲可租(0)」与「维修中(2)」的车辆：已租出的还在客户手上、
     * 已报废的无维修意义，都不应出现在下拉里。
     * <p>
     * 注意这里<b>不过滤「已有进行中维修单」的车辆</b>：
     * 过滤掉后，用户会遇到「列表里找不到这辆车，但系统又说它已有维修单」的死局，
     * 无法定位到那张单去处理。保留它，让用户能选中并收到
     * {@link #addRepair} 给出的「已有进行中的维修单」明确提示，才是可操作的路径。
     *
     * @return 可送修车辆列表（含类型名称）
     */
    public List<BikeDTO> listRepairableBikes() {
        return bikeService.listRepairableBikes();
    }

    /**
     * 故障类型字典（前端下拉数据源）
     *
     * @return 预置的故障/维修类型列表
     */
    public List<String> listFaultTypes() {
        return FAULT_TYPES;
    }

    /**
     * 维修单状态字典（供前端下拉/筛选项，含状态码与中文名）
     *
     * @return 每项 {status: 状态码, statusName: 中文名}
     */
    public List<Map<String, Object>> listStatusOptions() {
        List<Map<String, Object>> options = new ArrayList<>(STATUS_CODES.size());
        for (Integer code : STATUS_CODES) {
            Map<String, Object> option = new HashMap<>();
            option.put("status", code);
            option.put("statusName", statusName(code));
            options.add(option);
        }
        return options;
    }

    // ==================================================================
    // 私有辅助
    // ==================================================================

    /**
     * 构造多条件动态查询：条件为空则跳过，最终 AND 组合
     *
     * @param repairNo  维修单号（模糊）
     * @param bikeIds   车辆ID集合（精确 in；null 表示不按车辆过滤）
     * @param faultType 故障类型（精确）
     * @param status    维修单状态（精确）
     * @return JPA Specification
     */
    private Specification<RepairRecord> buildSpec(String repairNo, Set<Long> bikeIds,
                                                  String faultType, Integer status) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(repairNo)) {
                predicates.add(cb.like(root.get("repairNo"), "%" + repairNo.trim() + "%"));
            }
            if (bikeIds != null) {
                predicates.add(root.get("bikeId").in(bikeIds));
            }
            if (StringUtils.hasText(faultType)) {
                predicates.add(cb.equal(root.get("faultType"), faultType.trim()));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * 查出维修单，不存在则抛 404
     *
     * @param id 维修单ID
     * @return 维修单实体
     */
    private RepairRecord requireRepair(Long id) {
        if (id == null) {
            throw new BizException("维修单ID不能为空");
        }
        return repairRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("维修单不存在或已被删除"));
    }

    /**
     * 查出车辆，不存在则抛 404
     *
     * @param bikeId 车辆ID
     * @return 车辆实体
     */
    private Bike requireBike(Long bikeId) {
        if (bikeId == null) {
            throw new BizException("送修车辆不能为空");
        }
        return bikeRepository.findById(bikeId)
                .orElseThrow(() -> BizException.notFound("车辆不存在或已被删除"));
    }

    /**
     * 校验维修单处于「维修中」状态，否则拒绝该操作
     * 已完成/判定报废是终态留档，不允许再编辑、删除或重复结单。
     *
     * @param record 维修单
     * @param action 操作名（用于拼接提示语，如「编辑」「完成」）
     */
    private void requireRepairing(RepairRecord record, String action) {
        if (!Objects.equals(record.getStatus(), STATUS_REPAIRING)) {
            throw new BizException(String.format("维修单当前为「%s」，不允许%s",
                    statusName(record.getStatus()), action));
        }
    }

    /**
     * 生成唯一维修单号，格式：R + 送修日期(yyyyMMdd) + 3位序号
     * 例如 2024-09-25 的第 1 张单为 R20240925001。
     * <p>
     * 从 001 递增尝试直到找到未被占用的号；由于 repair_no 有唯一索引，
     * 即使极端并发下撞号，数据库也会拒绝写入而不会产生重复单号。
     *
     * @param reportDate 送修日期
     * @return 唯一维修单号
     */
    private String generateRepairNo(LocalDate reportDate) {
        String prefix = "R" + reportDate.format(NO_DATE_FORMAT);
        for (int seq = 1; seq <= MAX_NO_RETRY; seq++) {
            String candidate = prefix + String.format("%03d", seq);
            if (!repairRepository.existsByRepairNo(candidate)) {
                return candidate;
            }
        }
        throw new BizException("当日维修单号已达上限，请联系管理员");
    }

    /**
     * 批量装载维修单涉及的车辆：bikeId → Bike
     * 一次 findAllById 拿全，避免逐条维修单都查一次车辆表。
     *
     * @param records 维修单列表
     * @return bikeId → 车辆；车辆已被删除时对应 key 不存在
     */
    private Map<Long, Bike> loadBikeMap(List<RepairRecord> records) {
        Set<Long> bikeIds = records.stream()
                .map(RepairRecord::getBikeId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (bikeIds.isEmpty()) {
            return Map.of();
        }
        return bikeRepository.findAllById(bikeIds).stream()
                .collect(Collectors.toMap(Bike::getId, bike -> bike));
    }

    /**
     * 单条实体转 DTO（自行装载类型名）
     *
     * @param record 维修单实体
     * @param bike   对应车辆，可为 null（车辆已被删除）
     * @return 含车辆信息的 DTO
     */
    private RepairDTO toDTO(RepairRecord record, Bike bike) {
        Collection<Long> typeIds = (bike == null || bike.getTypeId() == null)
                ? Set.of() : Set.of(bike.getTypeId());
        return toDTO(record, bike, bikeTypeService.getTypeNameMap(typeIds));
    }

    /**
     * 单条实体转 DTO（复用已装载的类型名映射，供列表批量场景使用）
     *
     * @param record      维修单实体
     * @param bike        对应车辆，可为 null
     * @param typeNameMap typeId → 类型名称
     * @return 含车辆信息的 DTO
     */
    private RepairDTO toDTO(RepairRecord record, Bike bike, Map<Long, String> typeNameMap) {
        String bikeNo = bike == null ? null : bike.getBikeNo();
        String brand = bike == null ? null : bike.getBrand();
        String typeName = (bike == null || bike.getTypeId() == null)
                ? null : typeNameMap.get(bike.getTypeId());
        return RepairDTO.of(record, bikeNo, typeName, brand, statusName(record.getStatus()));
    }

    /**
     * 状态码转中文名，用于列表展示与提示语拼接
     *
     * @param status 维修单状态码
     * @return 中文状态名（未知值给出可读提示）
     */
    private String statusName(Integer status) {
        return STATUS_NAMES.getOrDefault(status, "未知状态(" + status + ")");
    }

    /**
     * 截断超长文本，避免超出数据库列长度导致写入失败
     *
     * @param value     原始文本，可为 null
     * @param maxLength 最大长度
     * @param fieldName 字段中文名（用于提示语）
     * @return 去空格后的文本；null/空白返回 null
     */
    private String truncate(String value, int maxLength, String fieldName) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(fieldName + "不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /**
     * 构造空分页结果（车辆编号过滤无匹配时使用）
     *
     * @param pageNo   页码
     * @param pageSize 每页条数
     * @return 空的分页结构
     */
    private PageResult<RepairDTO> emptyPage(int pageNo, int pageSize) {
        PageResult<RepairDTO> empty = new PageResult<>();
        empty.setList(List.of());
        empty.setTotal(0);
        empty.setPage(pageNo);
        empty.setSize(pageSize);
        empty.setPages(0);
        return empty;
    }
}
