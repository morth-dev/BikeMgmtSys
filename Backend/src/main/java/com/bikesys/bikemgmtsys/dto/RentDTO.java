package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.RentRecord;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 租借记录展示对象
 * <p>
 * 在 {@link RentRecord} 基础上装配跨表可读信息（会员姓名/手机号、车辆编号/类型/品牌）
 * 与状态中文名，使前端一次请求即可渲染完整列表，无需再逐个查会员和车辆。
 * <p>
 * 本项目不做 JPA 关联映射，跨表字段由 Service 层批量装配后经静态工厂装入。
 */
@Data
public class RentDTO {

    /** 租借记录ID */
    private Long id;

    /** 租借单号（如 J20240925001） */
    private String rentNo;

    // ==================== 记录自身字段 ====================

    /** 起租时间 */
    private LocalDateTime rentTime;

    /** 应归还时间 */
    private LocalDateTime dueTime;

    /** 实际归还时间（租借中为空） */
    private LocalDateTime returnTime;

    /** 计费时长（小时，向上取整） */
    private Integer rentHours;

    /** 租金（元） */
    private BigDecimal rentFee;

    /** 本次收取的押金（元） */
    private BigDecimal deposit;

    /** 系统计算的逾期费（减免前，留痕用） */
    private BigDecimal originalOverdueFee;

    /** 实际收取的逾期费（元） */
    private BigDecimal overdueFee;

    /** 逾期费减免原因 */
    private String waiveReason;

    /** 实退押金（元） */
    private BigDecimal refundDeposit;

    /** 续租次数 */
    private Integer extendCount;

    /** 状态码：0租借中 1已归还 2已取消 */
    private Integer status;

    /** 状态中文名 */
    private String statusName;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    private LocalDateTime createdAt;

    // ==================== 会员侧（跨表装配） ====================

    /** 会员ID */
    private Long memberId;

    /** 会员姓名 */
    private String memberName;

    /** 会员手机号（催还时直接可用） */
    private String memberPhone;

    /** 会员等级码 */
    private String memberLevel;

    /** 会员等级中文名 */
    private String memberLevelName;

    // ==================== 车辆侧（跨表装配） ====================

    /** 车辆ID */
    private Long bikeId;

    /** 车辆编号 */
    private String bikeNo;

    /** 车辆类型名称 */
    private String typeName;

    /** 车辆品牌 */
    private String brand;

    // ==================== 结算预览（随时间变化的推算值） ====================

    /**
     * 结算预览：现在归还应收多少钱
     * 仅「租借中」的记录有推算意义；已归还记录中该字段为已结算的最终值
     */
    private RentPreviewDTO preview;

    /**
     * 构造展示对象
     *
     * @param record         租借记录实体
     * @param statusName     状态中文名
     * @param memberName     会员姓名，可为 null（会员已被删除）
     * @param memberPhone    会员手机号，可为 null
     * @param memberLevel    会员等级码，可为 null
     * @param memberLevelName 会员等级中文名，可为 null
     * @param bikeNo         车辆编号，可为 null（车辆已被删除）
     * @param typeName       车辆类型名称，可为 null
     * @param brand          车辆品牌，可为 null
     * @return 展示对象
     */
    public static RentDTO of(RentRecord record, String statusName,
                             Long memberId, String memberName, String memberPhone,
                             String memberLevel, String memberLevelName,
                             String bikeNo, String typeName, String brand) {
        RentDTO dto = new RentDTO();
        dto.setId(record.getId());
        dto.setRentNo(record.getRentNo());
        dto.setRentTime(record.getRentTime());
        dto.setDueTime(record.getDueTime());
        dto.setReturnTime(record.getReturnTime());
        dto.setRentHours(record.getRentHours());
        dto.setRentFee(record.getRentFee());
        dto.setDeposit(record.getDeposit());
        dto.setOriginalOverdueFee(record.getOriginalOverdueFee());
        dto.setOverdueFee(record.getOverdueFee());
        dto.setWaiveReason(record.getWaiveReason());
        dto.setRefundDeposit(record.getRefundDeposit());
        dto.setExtendCount(record.getExtendCount());
        dto.setStatus(record.getStatus());
        dto.setStatusName(statusName);
        dto.setRemark(record.getRemark());
        dto.setCreatedAt(record.getCreatedAt());

        dto.setMemberId(memberId != null ? memberId : record.getMemberId());
        dto.setMemberName(memberName);
        dto.setMemberPhone(memberPhone);
        dto.setMemberLevel(memberLevel);
        dto.setMemberLevelName(memberLevelName);

        dto.setBikeId(record.getBikeId());
        dto.setBikeNo(bikeNo);
        dto.setTypeName(typeName);
        dto.setBrand(brand);
        return dto;
    }
}
