package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.RepairRecord;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 维修单列表/详情展示对象
 * <p>
 * 相比实体 {@link RepairRecord} 多出车辆侧字段（bikeNo / typeName / brand）：
 * repair_record 表只存 bike_id 外键值，而维修列表需要直接展示
 * 「B20240004 山地车 永久」这类信息，因此由 Service 层批量装配后填充进来，
 * 避免把连表结果塞回实体。
 */
@Data
public class RepairDTO {

    /** 维修单ID */
    private Long id;

    /** 维修单号（如 R20240925001） */
    private String repairNo;

    /** 送修车辆ID */
    private Long bikeId;

    /** 车辆编号（由 Service 层填充） */
    private String bikeNo;

    /** 车辆类型名称（由 Service 层填充） */
    private String typeName;

    /** 车辆品牌（由 Service 层填充） */
    private String brand;

    /** 故障/维修类型 */
    private String faultType;

    /** 故障描述 */
    private String description;

    /** 送修日期 */
    private LocalDate reportDate;

    /** 完成日期（维修中为空） */
    private LocalDate finishDate;

    /** 维修费用（元） */
    private BigDecimal cost;

    /** 维修人 */
    private String repairman;

    /** 维修单状态：0维修中 1已完成 2判定报废 */
    private Integer status;

    /** 状态中文名（如 维修中），由 Service 层填充，前端无需再维护字典 */
    private String statusName;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 最后更新时间 */
    private LocalDateTime updatedAt;

    /**
     * 由实体组装展示对象（车辆侧三个字段由调用方先行填充）
     *
     * @param record      维修单实体
     * @param bikeNo      车辆编号
     * @param typeName    车辆类型名称
     * @param brand       车辆品牌
     * @param statusName  维修单状态中文名
     * @return 列表/详情用的 DTO
     */
    public static RepairDTO of(RepairRecord record, String bikeNo, String typeName,
                               String brand, String statusName) {
        RepairDTO dto = new RepairDTO();
        dto.setId(record.getId());
        dto.setRepairNo(record.getRepairNo());
        dto.setBikeId(record.getBikeId());
        dto.setBikeNo(bikeNo);
        dto.setTypeName(typeName);
        dto.setBrand(brand);
        dto.setFaultType(record.getFaultType());
        dto.setDescription(record.getDescription());
        dto.setReportDate(record.getReportDate());
        dto.setFinishDate(record.getFinishDate());
        dto.setCost(record.getCost());
        dto.setRepairman(record.getRepairman());
        dto.setStatus(record.getStatus());
        dto.setStatusName(statusName);
        dto.setRemark(record.getRemark());
        dto.setCreatedAt(record.getCreatedAt());
        dto.setUpdatedAt(record.getUpdatedAt());
        return dto;
    }
}
