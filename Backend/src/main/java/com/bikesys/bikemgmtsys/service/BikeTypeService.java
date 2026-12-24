package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.TypeCountVO;
import com.bikesys.bikemgmtsys.entity.BikeType;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.BTypeRepository;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 车辆类型业务层
 * <p>
 * 归属「车辆管理」模块（前端 车辆类型 页 bike/type），负责类型的增删改查，
 * 同时作为车辆侧的类型查询入口：{@link BikeService} 在入库、编辑、列表渲染时
 * 都通过本类获取类型名称，避免两个 Service 各自持有类型仓库。
 * <p>
 * 业务规则：
 * 1. 类型名称非空且唯一（数据库层已有 uk_type_name 唯一索引，这里提前拦截以给出友好提示）
 * 2. 类型下仍有车辆时禁止删除（bike.type_id 外键引用）
 */
@Service
public class BikeTypeService {

    /** 类型名称最大长度，与 bike.sql 中 name VARCHAR(50) 保持一致 */
    private static final int MAX_NAME_LENGTH = 50;

    /** 备注最大长度，与 bike.sql 中 remark VARCHAR(255) 保持一致 */
    private static final int MAX_REMARK_LENGTH = 255;

    private final BTypeRepository bTypeRepository;
    private final BikeRepository bikeRepository;

    public BikeTypeService(BTypeRepository bTypeRepository, BikeRepository bikeRepository) {
        this.bTypeRepository = bTypeRepository;
        this.bikeRepository = bikeRepository;
    }

    // ==================================================================
    // 查
    // ==================================================================

    /**
     * 全部车辆类型
     * 车辆列表搜索栏、新增/编辑弹窗的类型下拉、类型管理页列表共用此数据源。
     *
     * @return 按 id 升序的类型列表
     */
    public List<BikeType> listTypes() {
        return bTypeRepository.findAll(Sort.by(Sort.Direction.ASC, "id"));
    }

    /**
     * 按类型聚合车辆数量
     * 以类型表为基准左连车辆：没有车辆的类型也会返回 total=0，
     * 这样类型管理页能直观看到「哪些类型还没挂车」。
     *
     * @return 每个类型一条统计记录，按类型 id 升序
     */
    public List<TypeCountVO> countGroupByType() {
        // 一次分组聚合拿到「有车的类型」计数，再与全量类型左连接合并
        Map<Long, Long> countMap = new HashMap<>();
        for (Object[] row : bikeRepository.countGroupByTypeId()) {
            if (row[0] == null) {
                continue; // 脏数据：type_id 为空的车辆不计入任何类型
            }
            countMap.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }

        return listTypes().stream()
                .map(type -> new TypeCountVO(
                        type.getId(),
                        type.getName(),
                        countMap.getOrDefault(type.getId(), 0L)))
                .toList();
    }

    /**
     * 判断类型是否存在
     * 车辆入库/编辑时校验 typeId 是否指向真实类型。
     *
     * @param typeId 类型ID，可为 null
     * @return true=存在，false=不存在或 typeId 为 null
     */
    public boolean existsType(Long typeId) {
        return typeId != null && bTypeRepository.existsById(typeId);
    }

    /**
     * 查询单个类型名称，供车辆 DTO 填充 typeName
     *
     * @param typeId 类型ID，可为 null
     * @return 类型名称；类型不存在或 typeId 为 null 时返回 null
     */
    public String getTypeName(Long typeId) {
        if (typeId == null) {
            return null;
        }
        return bTypeRepository.findById(typeId).map(BikeType::getName).orElse(null);
    }

    /**
     * 批量查询类型名称：typeId → 类型名称
     * 车辆列表渲染时一次性装载，避免逐条车辆都查一次类型表（N+1 查询）。
     *
     * @param typeIds 类型ID集合，可为空
     * @return typeId → 名称；类型已被删除时对应 key 不存在
     */
    public Map<Long, String> getTypeNameMap(Collection<Long> typeIds) {
        if (typeIds == null || typeIds.isEmpty()) {
            return Map.of();
        }
        return bTypeRepository.findAllById(typeIds).stream()
                .collect(Collectors.toMap(BikeType::getId, BikeType::getName));
    }

    // ==================================================================
    // 增
    // ==================================================================

    /**
     * 新增车辆类型
     *
     * @param type 待新增类型（name 必填且唯一）
     * @return 保存后带自增主键的类型
     */
    @Transactional
    public BikeType addType(BikeType type) {
        if (type == null) {
            throw new BizException("类型数据不能为空");
        }

        String name = normalizeName(type.getName());
        if (bTypeRepository.existsByName(name)) {
            throw new BizException("类型名称已存在");
        }
        type.setId(null); // 忽略前端可能传入的 id，一律走新增
        type.setName(name);
        type.setRemark(normalizeRemark(type.getRemark()));

        return bTypeRepository.save(type);
    }

    // ==================================================================
    // 改
    // ==================================================================

    /**
     * 修改车辆类型
     * 名称改动需要查重（排除自身），备注可改。
     *
     * @param id   类型ID
     * @param form 前端提交的新数据
     * @return 修改后的类型
     */
    @Transactional
    public BikeType updateType(Long id, BikeType form) {
        if (form == null) {
            throw new BizException("修改数据不能为空");
        }
        BikeType type = requireType(id);

        String name = normalizeName(form.getName());
        // 查重时排除自身：只有换成「别人已占用」的名称才算冲突
        bTypeRepository.findByName(name)
                .filter(other -> !Objects.equals(other.getId(), id))
                .ifPresent(other -> {
                    throw new BizException("类型名称已存在");
                });

        type.setName(name);
        type.setRemark(normalizeRemark(form.getRemark()));

        return bTypeRepository.save(type);
    }

    // ==================================================================
    // 删
    // ==================================================================

    /**
     * 删除车辆类型
     * 删除前校验引用：该类型下仍有车辆时禁止删除，避免产生悬挂的 type_id。
     *
     * @param id 类型ID
     */
    @Transactional
    public void deleteType(Long id) {
        BikeType type = requireType(id);

        long used = bikeRepository.countByTypeId(id);
        if (used > 0) {
            throw new BizException(String.format("「%s」下仍有 %d 辆车，请先转移或删除这些车辆",
                    type.getName(), used));
        }

        bTypeRepository.delete(type);
    }

    // ==================================================================
    // 私有辅助
    // ==================================================================

    /**
     * 查类型，不存在则抛 404 业务异常
     *
     * @param id 类型ID
     * @return 类型实体
     */
    private BikeType requireType(Long id) {
        if (id == null) {
            throw new BizException("类型ID不能为空");
        }
        return bTypeRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("车辆类型不存在或已被删除"));
    }

    /**
     * 校验并规整类型名称：非空、去空格、长度限制
     *
     * @param raw 原始名称
     * @return 规整后的名称
     */
    private String normalizeName(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException("类型名称不能为空");
        }
        String name = raw.trim();
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException("类型名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        return name;
    }

    /**
     * 规整备注：空串统一转为 null（数据库存 NULL 而非空字符串），并做长度限制
     *
     * @param raw 原始备注
     * @return 规整后的备注，可为 null
     */
    private String normalizeRemark(String raw) {
        if (raw == null) {
            return null;
        }
        String remark = raw.trim();
        if (remark.isEmpty()) {
            return null;
        }
        if (remark.length() > MAX_REMARK_LENGTH) {
            throw new BizException("备注不能超过 " + MAX_REMARK_LENGTH + " 个字符");
        }
        return remark;
    }
}
