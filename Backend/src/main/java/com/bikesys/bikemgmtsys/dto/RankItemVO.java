package com.bikesys.bikemgmtsys.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 通用排行项（统计报表的各类「Top N」榜单）
 * <p>
 * 热门车辆、热门车型、故障类型分布、高频故障车共用这一个结构，
 * 避免为每种榜单各建一个几乎相同的 VO。
 * <p>
 * 刻意不用 Map&lt;String,Object&gt; 承载：排行项要同时携带
 * 「标识、展示名、次数、金额」四类信息，用 Map 前端只能靠约定猜字段名，
 * 一旦后端改字段名不会有任何编译期报错，改到线上才发现。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RankItemVO {

    /**
     * 业务标识（供前端做钻取跳转）
     * 车辆榜单为 bikeId，车型榜单为 typeId，故障类型榜单为故障类型原文
     */
    private String key;

    /** 展示名称：车辆编号 / 车型名称 / 故障类型 */
    private String name;

    /** 次数：租借次数、送修次数等 */
    private long count;

    /** 金额：该条目对应的收入或费用合计（无金额概念的榜单为 0） */
    private BigDecimal amount;

    /**
     * 便捷工厂：金额缺省视为 0
     * 避免调用方到处写 BigDecimal.ZERO，也防止金额为 null 传到前端
     */
    public static RankItemVO of(String key, String name, long count, BigDecimal amount) {
        return new RankItemVO(key, name, count, amount == null ? BigDecimal.ZERO : amount);
    }
}
