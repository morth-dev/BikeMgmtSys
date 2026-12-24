package com.bikesys.bikemgmtsys.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 车辆利用率视图对象
 * <p>
 * <b>重要口径说明（本指标的分子分母都是全历史，不受页面时间范围影响）</b>：
 * <pre>
 *   利用率 = 累计出租时长 ÷ 可租总时长
 *   可租总时长 = Σ(每辆未报废车辆 从入库至今的小时数)
 * </pre>
 * 之所以是全历史指标：分母是「这些车被拥有以来一共多长时间」，
 * 若只截取近 3 个月的分母却配上全历史的分子，会算出大于 100% 的荒唐值。
 * 前端必须把它与时间范围解耦展示（单独标注「全部历史」），
 * 否则用户切换时间范围时会以为利用率算错了。
 * <p>
 * <b>为什么分母排除报废车</b>：报废车已无法产生收入，其保有期留在分母里
 * 会永久拖低利用率。本项目 5 辆车中 2 辆已报废（40%），
 * 不排除的话指标会凭空低 40%，完全失去指导意义。
 * 分子同步排除报废车的历史出租时长，保持两侧口径一致。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UtilizationVO {

    /** 参与计算的车辆数（未报废车辆） */
    private long activeBikes;

    /** 累计出租时长（小时） */
    private BigDecimal rentedHours;

    /** 可租总时长（小时）= Σ 未报废车辆 入库至今小时数 */
    private BigDecimal availableHours;

    /** 利用率百分比（保留 1 位小数，如 12.2） */
    private double rate;

    /** 平均每车出租时长（小时），用于横向比较各车使用强度 */
    private BigDecimal avgHoursPerBike;
}
