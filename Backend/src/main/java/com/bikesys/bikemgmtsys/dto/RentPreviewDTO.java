package com.bikesys.bikemgmtsys.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 租借结算预览值对象
 * <p>
 * 「如果要现在归还，会收多少钱」—— 由 RentService 按当前时间 + 配置费率算好后装入。
 * <p>
 * 为什么单独建一个类而不是把字段平铺进 {@link RentDTO}：
 * 这些字段是<b>随时间变化</b>的推算值，与租借记录本身存储的<b>已结算事实</b>是
 * 两种性质的数据。分开存放能让「已发生的事实」与「此刻的推算」在代码上一目了然，
 * 避免前端误把预览值当作已入账金额展示。
 * <p>
 * 对「已归还 / 已取消」的记录，本对象三费均为已结算的最终值（不再随时间变化）。
 */
@Data
public class RentPreviewDTO {

    /**
     * 已租时长（小时，向上取整）
     * 租借中=从起租至今；已归还=实际计费时长
     */
    private Integer elapsedHours;

    /**
     * 是否已逾期
     * 租借中且当前时间超过应还时间时为 true
     */
    private Boolean overdue;

    /**
     * 逾期分钟数（原始值，不取整）
     * 用于展示「逾期 1 小时 25 分钟」，也用于与宽限期比较
     */
    private Long overdueMinutes;

    /**
     * 逾期小时数（向上取整，已扣除宽限期）
     * 逾期费 = 本值 × 逾期费率
     */
    private Integer overdueHours;

    /**
     * 是否处于「宽限期内」而不计逾期费
     * 用于向前端解释「明明逾期了为什么没收费」
     */
    private Boolean withinGrace;

    /**
     * 租金（元）= 计时小时数 × 租金单价
     */
    private BigDecimal rentFee;

    /**
     * 逾期费（元）= 逾期小时数 × 逾期费率
     */
    private BigDecimal overdueFee;

    /**
     * 实退押金（元）= 押金 - 逾期费，不足则为 0
     */
    private BigDecimal refundDeposit;

    /**
     * 押金不足抵扣时，会员需另行补缴的金额
     * = 逾期费 - 押金（仅当逾期费 > 押金时为正数，否则为 0）
     */
    private BigDecimal extraPayable;

    public static RentPreviewDTO of(Integer elapsedHours, boolean overdue, long overdueMinutes,
                                    int overdueHours, boolean withinGrace,
                                    BigDecimal rentFee, BigDecimal overdueFee, BigDecimal deposit,
                                    BigDecimal refundDeposit) {
        RentPreviewDTO dto = new RentPreviewDTO();
        dto.setElapsedHours(elapsedHours);
        dto.setOverdue(overdue);
        dto.setOverdueMinutes(overdueMinutes);
        dto.setOverdueHours(overdueHours);
        dto.setWithinGrace(withinGrace);
        dto.setRentFee(rentFee);
        dto.setOverdueFee(overdueFee);
        dto.setRefundDeposit(refundDeposit);
        // 补缴额 = 逾期费 - 押金（押金不足以抵扣的部分），负值归零。
        // 注意：不能用 refDeposit 反推（它已被归零过），必须用「逾期费 - 押金」原始差额。
        BigDecimal extra = overdueFee.subtract(deposit);
        dto.setExtraPayable(extra.signum() > 0 ? extra : BigDecimal.ZERO);
        return dto;
    }
}
