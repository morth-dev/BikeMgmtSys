package com.bikesys.bikemgmtsys.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 月度趋势项（租借趋势图 / 维修成本趋势图）
 * <p>
 * 关键设计：年份和月份分开存、同时提供 label。
 * <p>
 * 为什么不直接存 "2024-09" 字符串：
 * 前端要做「只显示有数据的月份」补零填充和排序，字符串排序在跨年时会出错
 * （"2024-10" &lt; "2024-9"），必须能拿到数字才能正确排序。
 * 为什么不只存数字：
 * 每个图表都要自己拼 "年-月" 显示文本，容易各处拼得不一样（09 还是 9）。
 * 两者都提供，前端排序用数字、显示用 label。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TrendItemVO {

    /** 年份，如 2024 */
    private int year;

    /** 月份 1-12 */
    private int month;

    /** 显示用标签，如 "2024-09"（月份补零，保证视觉对齐） */
    private String label;

    /** 单数：租借单数或报修单数 */
    private long count;

    /**
     * 金额一：租借趋势为「租金收入」，维修趋势为「维修费用」
     * 用同一个字段承载两种语义，因为任何时刻一个图表只会用一种。
     */
    private BigDecimal amount;

    /**
     * 金额二：仅租借趋势使用（逾期费收入）
     * 维修趋势固定为 0。之所以单列而不合并进 amount：
     * 租金与逾期费是两种性质不同的收入，合并后就看不出「罚了多少」。
     */
    private BigDecimal amount2;

    /**
     * 便捷工厂：自动生成补零的 label
     *
     * @param year  年份
     * @param month 月份 1-12
     * @param count 单数
     * @param a1    主金额（租金 / 维修费）
     * @param a2    次金额（逾期费，维修趋势传 0）
     */
    public static TrendItemVO of(int year, int month, long count, BigDecimal a1, BigDecimal a2) {
        String label = year + "-" + (month < 10 ? "0" + month : String.valueOf(month));
        return new TrendItemVO(year, month, label, count,
                a1 == null ? BigDecimal.ZERO : a1,
                a2 == null ? BigDecimal.ZERO : a2);
    }

    /** 主金额 + 次金额的合计（营业收入 = 租金 + 逾期费） */
    public BigDecimal getTotal() {
        return (amount == null ? BigDecimal.ZERO : amount)
                .add(amount2 == null ? BigDecimal.ZERO : amount2);
    }
}
