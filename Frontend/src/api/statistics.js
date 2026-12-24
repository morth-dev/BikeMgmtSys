import axios from 'axios'

/**
 * 统计报表专用请求实例
 * 与其它 api 模块同配置（5 秒超时足够：都是数据库聚合查询，不调用大模型）
 */
const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/* ===================== 车辆概况 ===================== */

/**
 * 车辆概况与利用率
 *
 * 注意：这是**全历史指标**，不接收时间范围参数。
 * 车辆总数、状态分布、利用率都是「车队现状」，
 * 利用率的分母是「每辆车从入库至今的可租时长」，本身就是累计量。
 * 若切换时间范围时也去重取它，会让人误以为范围会影响这些数字。
 */
export function getOverview() {
    return request.get('/api/statistics/overview')
}

/** 单独获取车辆利用率（全历史） */
export function getUtilization() {
    return request.get('/api/statistics/utilization')
}

/* ===================== 租借趋势 ===================== */

/**
 * 租借趋势与热门车型
 * @param {Object} params { rangeType, customStart, customEnd }
 *
 * 口径：单数与热门榜按「起租时间」统计，收入按「归还时间」统计；
 * 已取消的租借一律不计入。
 */
export function getRentStatistics(params) {
    return request.get('/api/statistics/rent', { params })
}

/* ===================== 收入与押金 ===================== */

/**
 * 收入与押金统计
 * @param {Object} params { rangeType, customStart, customEnd }
 *
 * 口径：收入按「归还时间」归属（钱什么时候收到算哪个月）；
 * 收取押金按起租时间、退还押金按归还时间；
 * heldNow 为时点值（当前仍押在租借中的押金）。
 */
export function getRevenueStatistics(params) {
    return request.get('/api/statistics/revenue', { params })
}

/* ===================== 维修成本 ===================== */

/**
 * 维修成本与故障分析
 * @param {Object} params { rangeType, customStart, customEnd }
 *
 * 口径：按「报修日期」归属月份；
 * 报修量统计全部状态，维修费用只累加已完成单据。
 */
export function getRepairStatistics(params) {
    return request.get('/api/statistics/repair', { params })
}

/* ===================== 字典 ===================== */

/** 时间范围字典（本月 / 近 3 个月 / 近 12 个月 / 自定义区间） */
export function listRangeOptions() {
    return request.get('/api/statistics/range-options')
}
