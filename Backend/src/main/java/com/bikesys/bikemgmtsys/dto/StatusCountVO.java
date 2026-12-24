package com.bikesys.bikemgmtsys.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 单个车辆状态的统计项
 * <p>
 * 用于工作台「车辆使用状态分布」图表：一次请求拿到 4 个状态各自的车辆数，
 * 同时带上状态中文名，前端无需再维护一份状态字典。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class StatusCountVO {

    /** 状态码：0空闲可租 1已租出 2维修中 3已报废 */
    private Integer status;

    /** 状态中文名（如 空闲可租） */
    private String statusName;

    /** 该状态下的车辆数量 */
    private long total;
}
