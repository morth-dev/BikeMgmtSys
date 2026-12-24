package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.service.StatisticsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 统计报表控制器
 * <p>
 * 挂在 /api/statistics 下，按四个业务维度分四个接口。
 * <p>
 * <b>为什么按维度拆成四个接口而不是一个大接口</b>：
 * 四个维度的刷新频率与依赖不同（车辆概况是全历史、另三个跟时间范围走），
 * 合成一个接口会让前端每次切换时间范围都得重取车辆概况，
 * 也会让任一维度出错时整页空白。分接口后各卡片可独立失败、独立重试。
 * <p>
 * <b>车辆概况接口刻意不接收时间范围参数</b>：它的数据（车辆数、利用率）
 * 本身就是全历史指标，接收后忽略反而会让调用方误以为切范围会影响它。
 */
@RestController
@RequestMapping("/api/statistics")
@CrossOrigin(origins = "http://localhost:5173")
public class StatisticsController {

    private final StatisticsService statisticsService;

    public StatisticsController(StatisticsService statisticsService) {
        this.statisticsService = statisticsService;
    }

    /**
     * 车辆概况与利用率（全历史，不接收时间范围）
     */
    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return statisticsService.overview();
    }

    /**
     * 单独获取车辆利用率（全历史指标）
     */
    @GetMapping("/utilization")
    public Object utilization() {
        return statisticsService.utilization();
    }

    /**
     * 租借趋势与热门车型
     *
     * @param rangeType   时间范围类型：THIS_MONTH / LAST_3_MONTHS / LAST_12_MONTHS / CUSTOM
     * @param customStart 自定义起始日期（rangeType=CUSTOM 时必填）
     * @param customEnd   自定义结束日期（rangeType=CUSTOM 时必填）
     */
    @GetMapping("/rent")
    public Map<String, Object> rent(
            @RequestParam(required = false) String rangeType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate customStart,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate customEnd) {
        return statisticsService.rentAnalysis(
                statisticsService.resolveRange(rangeType, customStart, customEnd));
    }

    /**
     * 收入与押金统计
     */
    @GetMapping("/revenue")
    public Map<String, Object> revenue(
            @RequestParam(required = false) String rangeType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate customStart,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate customEnd) {
        return statisticsService.revenueAnalysis(
                statisticsService.resolveRange(rangeType, customStart, customEnd));
    }

    /**
     * 维修成本与故障分析
     */
    @GetMapping("/repair")
    public Map<String, Object> repair(
            @RequestParam(required = false) String rangeType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate customStart,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate customEnd) {
        return statisticsService.repairAnalysis(
                statisticsService.resolveRange(rangeType, customStart, customEnd));
    }

    /**
     * 时间范围字典（前端下拉框）
     */
    @GetMapping("/range-options")
    public List<Map<String, Object>> rangeOptions() {
        return statisticsService.rangeOptions();
    }
}
