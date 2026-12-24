package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.BikeDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.StatusCountVO;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.BikeType;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.RentRepository;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 车辆业务层
 * <p>
 * 负责车辆入库登记、信息维护、状态流转（租借/维修/报废生命周期）、条件分页查询。
 * 所有业务规则与参数校验在 Service 内完成；非法操作一律抛 {@link BizException}，
 * 由 GlobalExceptionHandler 统一转为 {code, message} 返回前端。
 */
@Service
public class BikeService {

    /** 状态含义：0=空闲可租 1=已租出 2=维修中 3=已报废（与 bike.sql、前端保持一致） */
    private static final Map<Integer, String> STATUS_NAMES = Map.of(
            0, "空闲可租",
            1, "已租出",
            2, "维修中",
            3, "已报废"
    );

    /** 状态码展示顺序：Map.of 不保证遍历顺序，图表需要稳定顺序故单独声明 */
    private static final List<Integer> STATUS_CODES = List.of(0, 1, 2, 3);

    /** 空闲可租状态码（工作台可租车辆统计、快捷租车下拉均以此为准） */
    private static final int STATUS_AVAILABLE = 0;

    /**
     * 状态流转机：key=当前状态，value=允许流转到的目标状态集合
     * <p>
     * 0 空闲可租 → 1 租出 / 2 送修
     * 1 已租出   → 0 归还（不可直接送修/报废）
     * 2 维修中   → 0 修复 / 3 报废判定
     * 3 已报废   → 终态，不允许再流转
     */
    private static final Map<Integer, Set<Integer>> ALLOWED_TRANSITIONS = Map.of(
            0, Set.of(1, 2),
            1, Set.of(0),
            2, Set.of(0, 3),
            3, Set.of()
    );

    /** 分页参数上限：防止前端传入过大 size 拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    private final BikeRepository bikeRepository;
    private final BikeTypeService bikeTypeService;
    private final RentRepository rentRepository;
    private final RepairRepository repairRepository;

    public BikeService(BikeRepository bikeRepository, BikeTypeService bikeTypeService,
                       RentRepository rentRepository, RepairRepository repairRepository) {
        this.bikeRepository = bikeRepository;
        this.bikeTypeService = bikeTypeService;
        this.rentRepository = rentRepository;
        this.repairRepository = repairRepository;
    }

    // ==================================================================
    // 一、增 —— 车辆入库
    // ==================================================================

    /**
     * 单车入库（新增一辆车）
     * 依次执行：编号非空校验 → 编号去空格 → 编号查重 → 类型校验 → 状态缺省补 0
     *
     * @param bike 待入库车辆（bikeNo、typeId 必填）
     * @return 保存后带自增主键的车辆
     */
    public Bike addBike(Bike bike) {
        // ① 入参非空 + bikeNo 非空校验
        if (bike == null || !StringUtils.hasText(bike.getBikeNo())) {
            throw new BizException("车辆编号不能为空");
        }
        // 去除前后空格
        bike.setBikeNo(bike.getBikeNo().trim());

        // ② bikeNo 查重（数据库层面编号唯一，提前拦截更友好）
        if (bikeRepository.existsByBikeNo(bike.getBikeNo())) {
            throw new BizException("车辆编号已存在");
        }

        // ③ typeId 非空校验 + 类型必须真实存在（外键，关联 bike_type.id）
        requireTypeExists(bike.getTypeId());

        // ④ status 缺省为 0（空闲可租）
        if (bike.getStatus() == null) {
            bike.setStatus(0);
        }

        // ⑤ 入库状态只能是 0空闲可租 / 2维修中：
        //    「已租出」必须由租借业务产生，「已报废」必须由流转机判定，
        //    允许直接新建会造出无租赁记录、无报废依据的脏数据
        if (!Objects.equals(bike.getStatus(), 0) && !Objects.equals(bike.getStatus(), 2)) {
            throw new BizException("入库状态只能选择「空闲可租」或「维修中」");
        }

        // 保存数据库
        return bikeRepository.save(bike);
    }

    /**
     * 批量新增自行车
     * 规则：
     * 1. 一条失败，整个批次回滚（@Transactional）
     * 2. 全部成功才提交
     * 3. 返回成功数量（与传入条数一致）
     *
     * @param bikes 待入库车辆列表
     * @return 成功入库数量
     */
    @Transactional
    public int batchAddBike(List<Bike> bikes) {
        if (bikes == null || bikes.isEmpty()) {
            throw new BizException("批量录入数据不能为空");
        }
        int successCount = 0;
        for (Bike bike : bikes) {
            addBike(bike); // 逐条走完整校验，重复编号/类型缺失等会抛异常 → 整个批次回滚
            successCount++;
        }
        return successCount;
    }

    // ==================================================================
    // 二、删
    // ==================================================================

    /**
     * 删除车辆
     * <p>
     * 依次校验：
     * <ol>
     *   <li>车辆存在；</li>
     *   <li>不是「已租出(1)」—— 车还在客户手上；</li>
     *   <li>不是「已报废(3)」—— 报废车是资产处置留档，需保留其生命周期记录；</li>
     *   <li><b>没有任何租借或维修记录</b> —— 详见下面的说明。</li>
     * </ol>
     * <b>为什么必须显式校验引用</b>：本项目实体间不做 JPA 关联映射
     * （只存 bike_id 外键值），因此 {@code ddl-auto=update} 自动建表时
     * <b>不会生成外键约束</b>。db/*.sql 里虽然写了外键，但那是参考脚本、
     * 不参与自动执行，不能依赖。无校验地删掉一辆有履历的车，会留下：
     * 租借单上「车辆编号」为空、维修统计里冒出「已删除车辆」、
     * 该车贡献过的收入与维修成本无法归因 —— 且数据库不会报任何错，
     * 属于最隐蔽的一类数据损坏。
     * <p>
     * 对确实要「下线」的车辆，正确做法是用状态流转改为「已报废」，而不是删除。
     *
     * @param id 车辆ID
     */
    @Transactional
    public void deleteBike(Long id) {
        Bike bike = requireBike(id);

        Integer status = bike.getStatus();
        if (Objects.equals(status, 1)) {
            throw new BizException("该车辆已租出，请先归还后再删除");
        }
        if (Objects.equals(status, 3)) {
            throw new BizException("该车辆已报废，不可删除（报废履历需保留，可直接停用）");
        }

        long rentCount = rentRepository.countByBikeId(id);
        if (rentCount > 0) {
            throw new BizException(String.format(
                    "车辆「%s」已有 %d 条租借记录，删除会让历史账目失去归属，无法删除；"
                            + "如需停用该车，请用状态流转改为「已报废」",
                    bike.getBikeNo(), rentCount));
        }

        long repairCount = repairRepository.countByBikeId(id);
        if (repairCount > 0) {
            throw new BizException(String.format(
                    "车辆「%s」已有 %d 条维修记录，删除会让维修成本统计失真，无法删除；"
                            + "如需停用该车，请用状态流转改为「已报废」",
                    bike.getBikeNo(), repairCount));
        }

        // 物联网设备绑定校验：车辆上挂着设备时不允许删除。
        // 原因：设备的绑定关系（device.bike_id）会变成悬空引用 ——
        // 设备仍会上报，但上报数据再也找不到归属车辆，
        // 且车辆侧的 device_id 镜像会永久指向一个不存在的车辆。
        // 正确做法是先解绑设备，再删除车辆。
        if (bike.getDeviceId() != null) {
            throw new BizException(String.format(
                    "车辆「%s」仍绑定着物联网设备，请先在设备台账中解绑后再删除",
                    bike.getBikeNo()));
        }

        bikeRepository.delete(bike);
    }

    // ==================================================================
    // 三、改 —— 信息维护
    // ==================================================================

    /**
     * 修改车辆信息
     * 可改编号/品牌/类型/位置/日期/备注；编号改动同样需要查重（排除自身），
     * 类型改动需要校验类型存在。状态不在此处修改，统一走 {@link #changeStatus}。
     *
     * @param id   待修改车辆ID
     * @param form 前端提交的新数据
     * @return 修改后的车辆（含类型名称）
     */
    @Transactional
    public BikeDTO updateBike(Long id, Bike form) {
        if (form == null) {
            throw new BizException("修改数据不能为空");
        }
        Bike bike = requireBike(id);

        // 已报废车辆是终态：信息不再允许修改
        if (Objects.equals(bike.getStatus(), 3)) {
            throw new BizException("该车辆已报废，不可修改");
        }

        // ① 编号：非空 + 去空格 + 查重（排除自身 id）
        if (!StringUtils.hasText(form.getBikeNo())) {
            throw new BizException("车辆编号不能为空");
        }
        String newBikeNo = form.getBikeNo().trim();
        bikeRepository.findByBikeNo(newBikeNo)
                .filter(other -> !Objects.equals(other.getId(), id))
                .ifPresent(other -> {
                    throw new BizException("车辆编号已存在");
                });
        bike.setBikeNo(newBikeNo);

        // ② 类型：非空 + 存在性校验
        requireTypeExists(form.getTypeId());
        bike.setTypeId(form.getTypeId());

        // ③ 其余可空字段直接覆盖（传 null 即清空该字段）
        bike.setBrand(form.getBrand());
        bike.setLocation(form.getLocation());
        bike.setPurchaseDate(form.getPurchaseDate());
        bike.setRemark(form.getRemark());

        Bike saved = bikeRepository.save(bike);
        return toDTO(saved);
    }

    /**
     * 状态流转唯一入口
     * <p>
     * 按流转机校验合法性，非法跳转直接拒绝（如 已租出 → 维修中，或 已报废 → 任意状态）。
     * <p>
     * <b>为什么用 saveAndFlush 而不是 save</b>：save 只是把变更挂进持久化上下文，
     * 真正的 UPDATE 会推迟到事务提交时才发出。那样一来，乐观锁冲突
     * （另一笔并发请求已改过这辆车）会在事务提交阶段才爆出来，
     * 届时已脱离本方法的调用栈，运维只能看到一堆无上下文的事务异常。
     * 用 saveAndFlush 让 UPDATE 立即执行，冲突就在本方法内以异常形式冒出来，
     * 由 GlobalExceptionHandler 统一转成「请刷新后重试」的友好提示。
     *
     * @param id           车辆ID
     * @param targetStatus 目标状态：0空闲可租 1已租出 2维修中 3已报废
     * @return 流转后的车辆（含类型名称）
     */
    @Transactional
    public BikeDTO changeStatus(Long id, Integer targetStatus) {
        Bike bike = requireBike(id);
        requireStatusValid(targetStatus);

        Integer current = bike.getStatus();
        Set<Integer> allowed = ALLOWED_TRANSITIONS.getOrDefault(current, Set.of());
        if (!allowed.contains(targetStatus)) {
            throw new BizException(String.format("状态流转不合法：不允许从「%s」变更为「%s」",
                    statusName(current), statusName(targetStatus)));
        }

        bike.setStatus(targetStatus);
        // updated_at 由 @UpdateTimestamp 自动刷新；saveAndFlush 让乐观锁立即生效
        return toDTO(bikeRepository.saveAndFlush(bike));
    }

    // ==================================================================
    // 四、查 —— 列表 / 详情 / 类型下拉
    // ==================================================================

    /**
     * 车辆分页 + 多条件组合查询
     * bikeNo / brand 模糊匹配；typeId / status 精确匹配；条件为 null 或空串则该条件不参与 SQL。
     *
     * @param page   页码，从 1 开始（小于 1 时按 1 处理）
     * @param size   每页条数（小于 1 按 10 处理，超过 100 按 100 处理）
     * @param bikeNo 车辆编号，模糊匹配
     * @param typeId 车辆类型ID，精确匹配
     * @param status 车辆状态，精确匹配
     * @param brand  品牌，模糊匹配
     * @return 分页结果（元素为含类型名称的 BikeDTO）
     */
    public PageResult<BikeDTO> pageBikes(Integer page, Integer size, String bikeNo,
                                         Long typeId, Integer status, String brand) {
        int pageNo = (page == null || page < 1) ? 1 : page;
        int pageSize = (size == null || size < 1) ? 10 : Math.min(size, MAX_PAGE_SIZE);
        // 新入库的排前面
        Pageable pageable = PageRequest.of(pageNo - 1, pageSize, Sort.by(Sort.Direction.DESC, "id"));

        Page<Bike> result = bikeRepository.findAll(buildSpec(bikeNo, typeId, status, brand), pageable);

        // 批量填充类型名（先一次性查出涉及的类型，避免逐条查询的 N+1）
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(collectTypeIds(result.getContent()));
        return PageResult.of(result, bike -> BikeDTO.of(bike, typeNameMap.get(bike.getTypeId())));
    }

    /**
     * 车辆详情
     *
     * @param id 车辆ID
     * @return 车辆详情（含类型名称）
     */
    public BikeDTO getBikeById(Long id) {
        return toDTO(requireBike(id));
    }

    /**
     * 全部车辆类型（车辆列表搜索栏、新增/编辑弹窗的类型下拉数据源）
     * 委托给 {@link BikeTypeService}，类型数据只由一个 Service 负责。
     *
     * @return 按 id 升序的类型列表
     */
    public List<BikeType> listTypes() {
        return bikeTypeService.listTypes();
    }

    // ==================================================================
    // 五、查 —— 可租车辆 / 工作台统计
    // ==================================================================

    /**
     * 全部空闲可租车辆（快捷租车页「选择车辆」下拉的数据源）
     * 只取 status=0 的车辆，并附带类型名称，前端可直接展示“B20240001 山地车”。
     *
     * @return 可租车辆列表（含类型名称）
     */
    public List<BikeDTO> listAvailableBikes() {
        List<Bike> bikes = bikeRepository.findByStatus(STATUS_AVAILABLE);
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(collectTypeIds(bikes));
        return bikes.stream()
                .map(bike -> BikeDTO.of(bike, typeNameMap.get(bike.getTypeId())))
                .toList();
    }

    /**
     * 地图查看页车辆数据源：仅返回已上报完整经纬度（lat/lng 均非空）的车辆
     * <p>
     * 包含全部状态（含已租出、维修中），因为地图页要反映车队的真实分布，
     * 状态筛选交由前端在已加载的点位上做，避免切换筛选条件重复请求。
     *
     * @return 带坐标的车辆列表（含类型名称），按 id 倒序
     */
    public List<BikeDTO> listMapBikes() {
        List<Bike> bikes = bikeRepository.findByLatIsNotNullAndLngIsNotNullOrderByIdDesc();
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(collectTypeIds(bikes));
        return bikes.stream()
                .map(bike -> BikeDTO.of(bike, typeNameMap.get(bike.getTypeId())))
                .toList();
    }

    /**
     * 全部可送修车辆（新建维修单弹窗「选择车辆」下拉数据源）
     * <p>
     * 只返回「空闲可租(0)」与「维修中(2)」的车辆：
     * 已租出(1) 的车还在客户手上不能送修，已报废(3) 是终态无维修意义。
     * 修复类的车辆也一并返回，是为了支持「已有维修单但需要重新选择车辆」的场景。
     *
     * @return 可送修车辆列表（含类型名称），按 id 倒序
     */
    public List<BikeDTO> listRepairableBikes() {
        List<Bike> bikes = bikeRepository.findAll(Sort.by(Sort.Direction.DESC, "id")).stream()
                .filter(bike -> Objects.equals(bike.getStatus(), STATUS_AVAILABLE)
                        || Objects.equals(bike.getStatus(), 2))
                .toList();
        Map<Long, String> typeNameMap = bikeTypeService.getTypeNameMap(collectTypeIds(bikes));
        return bikes.stream()
                .map(bike -> BikeDTO.of(bike, typeNameMap.get(bike.getTypeId())))
                .toList();
    }

    /**
     * 车辆总数（工作台统计卡片「车辆总数」）
     *
     * @return 全部车辆数量
     */
    public long countAll() {
        return bikeRepository.count();
    }

    /**
     * 指定状态的车辆数量（工作台统计卡片「可租车辆」等）
     *
     * @param status 车辆状态：0空闲可租 1已租出 2维修中 3已报废
     * @return 该状态下的车辆数
     */
    public long countByStatus(Integer status) {
        requireStatusValid(status);
        return bikeRepository.countByStatus(status);
    }

    /**
     * 状态分布统计（工作台「车辆使用状态分布」图表）
     * 固定按 0/1/2/3 的顺序返回四项，含状态中文名，前端无需再维护状态字典。
     *
     * @return 四种状态各自的车辆数
     */
    public List<StatusCountVO> countByStatusGroup() {
        return STATUS_CODES.stream()
                .map(status -> new StatusCountVO(
                        status,
                        statusName(status),
                        bikeRepository.countByStatus(status)))
                .toList();
    }

    // ==================================================================
    // 私有辅助
    // ==================================================================

    /**
     * 构造多条件动态查询：条件为空则跳过，最终 AND 组合
     *
     * @param bikeNo 车辆编号（模糊）
     * @param typeId 类型ID（精确）
     * @param status 状态（精确）
     * @param brand  品牌（模糊）
     * @return JPA Specification
     */
    private Specification<Bike> buildSpec(String bikeNo, Long typeId, Integer status, String brand) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(bikeNo)) {
                predicates.add(cb.like(root.get("bikeNo"), "%" + bikeNo.trim() + "%"));
            }
            if (StringUtils.hasText(brand)) {
                predicates.add(cb.like(root.get("brand"), "%" + brand.trim() + "%"));
            }
            if (typeId != null) {
                predicates.add(cb.equal(root.get("typeId"), typeId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * 查出车辆，不存在则抛 404 业务异常
     *
     * @param id 车辆ID
     * @return 车辆实体
     */
    private Bike requireBike(Long id) {
        if (id == null) {
            throw new BizException("车辆ID不能为空");
        }
        return bikeRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("车辆不存在或已被删除"));
    }

    /**
     * 校验车辆类型存在（typeId 为空视为不合法）
     *
     * @param typeId 车辆类型ID
     */
    private void requireTypeExists(Long typeId) {
        if (typeId == null) {
            throw new BizException("车辆类型不能为空");
        }
        if (!bikeTypeService.existsType(typeId)) {
            throw new BizException("车辆类型不存在，请重新选择");
        }
    }

    /**
     * 校验状态值属于 0/1/2/3
     *
     * @param status 待校验状态
     */
    private void requireStatusValid(Integer status) {
        if (status == null || !STATUS_NAMES.containsKey(status)) {
            throw new BizException("车辆状态不合法，仅支持 0空闲可租/1已租出/2维修中/3已报废");
        }
    }

    /**
     * 状态码转中文名，用于拼接面向用户的提示语
     *
     * @param status 状态码
     * @return 中文状态名（未知状态返回“未知状态(n)”）
     */
    private String statusName(Integer status) {
        return STATUS_NAMES.getOrDefault(status, "未知状态(" + status + ")");
    }

    /**
     * 单条实体转 DTO（查一次类型名）
     *
     * @param bike 车辆实体
     * @return 含类型名称的 DTO
     */
    private BikeDTO toDTO(Bike bike) {
        return BikeDTO.of(bike, bikeTypeService.getTypeName(bike.getTypeId()));
    }

    /**
     * 抽取列表中出现过的 typeId 集合
     * 作为批量装载类型名的入参，顺带过滤类型值为空的历史脏数据。
     *
     * @param bikes 车辆实体列表
     * @return 非空的 typeId 集合
     */
    private Set<Long> collectTypeIds(List<Bike> bikes) {
        return bikes.stream()
                .map(Bike::getTypeId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }
}
