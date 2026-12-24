package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.BikeDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.RepairDTO;
import com.bikesys.bikemgmtsys.entity.RepairRecord;
import com.bikesys.bikemgmtsys.service.RepairService;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 维修保养接口层
 * <p>
 * 对应前端「车辆管理 → 维修保养(bike/repair)」页面。
 * 只做 HTTP 转发与参数接收，业务规则与校验全部收敛在 {@link RepairService}；
 * 校验失败由 Service 抛业务异常，经 GlobalExceptionHandler 统一转 {code, message}。
 */
@RestController
@RequestMapping("/api/repair")
// 解决前端跨域问题（与其它 Controller 保持一致）
@CrossOrigin(origins = "http://localhost:5173")
public class RepairController {

    private final RepairService repairService;

    public RepairController(RepairService repairService) {
        this.repairService = repairService;
    }

    /**
     * 维修单分页 + 多条件查询
     * GET /api/repair/page?page=1&size=10&repairNo=&bikeNo=&faultType=&status=
     *
     * @param page      页码，从 1 开始
     * @param size      每页条数
     * @param repairNo  维修单号（模糊）
     * @param bikeNo    车辆编号（模糊）
     * @param faultType 故障类型（精确）
     * @param status    维修单状态（精确）：0维修中 1已完成 2判定报废
     * @return {list, total, page, size, pages}
     */
    @GetMapping("/page")
    public PageResult<RepairDTO> page(@RequestParam(defaultValue = "1") Integer page,
                                      @RequestParam(defaultValue = "10") Integer size,
                                      @RequestParam(required = false) String repairNo,
                                      @RequestParam(required = false) String bikeNo,
                                      @RequestParam(required = false) String faultType,
                                      @RequestParam(required = false) Integer status) {
        return repairService.pageRepairs(page, size, repairNo, bikeNo, faultType, status);
    }

    /**
     * 维修单详情
     * GET /api/repair/{id}
     *
     * @param id 维修单ID
     * @return 维修单详情（含车辆编号/类型/品牌）
     */
    @GetMapping("/{id}")
    public RepairDTO detail(@PathVariable Long id) {
        return repairService.getRepairById(id);
    }

    /**
     * 某辆车的维修历史
     * GET /api/repair/bike/{bikeId}
     *
     * @param bikeId 车辆ID
     * @return 该车的维修单列表（最新在前）
     */
    @GetMapping("/bike/{bikeId}")
    public List<RepairDTO> listByBike(@PathVariable Long bikeId) {
        return repairService.listByBike(bikeId);
    }

    /**
     * 创建维修单（同时把车辆置为「维修中」）
     * POST /api/repair
     *
     * @param record 维修单数据（bikeId、faultType、reportDate 必填）
     * @return 新建的维修单
     */
    @PostMapping
    public RepairDTO add(@RequestBody RepairRecord record) {
        return repairService.addRepair(record);
    }

    /**
     * 编辑维修单（仅「维修中」可编辑，不影响车辆状态）
     * PUT /api/repair/{id}
     *
     * @param id     维修单ID
     * @param record 新数据
     * @return 修改后的维修单
     */
    @PutMapping("/{id}")
    public RepairDTO update(@PathVariable Long id, @RequestBody RepairRecord record) {
        return repairService.updateRepair(id, record);
    }

    /**
     * 标记维修完成（车辆恢复为「空闲可租」）
     * PUT /api/repair/{id}/finish   请求体 {"cost": 120.00, "finishDate": "2024-09-25"}
     *
     * @param id     维修单ID
     * @param record 含费用、完成日期、维修人、备注
     * @return 完成后的维修单
     */
    @PutMapping("/{id}/finish")
    public RepairDTO finish(@PathVariable Long id, @RequestBody(required = false) RepairRecord record) {
        return repairService.finishRepair(id, record);
    }

    /**
     * 判定报废（车辆置为「已报废」）
     * PUT /api/repair/{id}/scrap
     *
     * @param id     维修单ID
     * @param record 含报废原因（remark）、可选费用
     * @return 报废后的维修单
     */
    @PutMapping("/{id}/scrap")
    public RepairDTO scrap(@PathVariable Long id, @RequestBody(required = false) RepairRecord record) {
        return repairService.scrapRepair(id, record);
    }

    /**
     * 删除维修单（语义为「取消维修」，车辆恢复为「空闲可租」）
     * DELETE /api/repair/{id}
     * 仅「维修中」可删除；已完成/判定报废是留档数据。
     *
     * @param id 维修单ID
     */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        repairService.deleteRepair(id);
    }

    /**
     * 可送修车辆下拉数据源
     * GET /api/repair/bikes
     * 只返回「空闲可租」与「维修中」的车辆（含类型名称）。
     *
     * @return 可送修车辆列表
     */
    @GetMapping("/bikes")
    public List<BikeDTO> repairableBikes() {
        return repairService.listRepairableBikes();
    }

    /**
     * 故障类型字典
     * GET /api/repair/fault-types
     *
     * @return 预置的故障/维修类型列表
     */
    @GetMapping("/fault-types")
    public List<String> faultTypes() {
        return repairService.listFaultTypes();
    }

    /**
     * 维修单状态字典（前端筛选项/标签颜色映射）
     * GET /api/repair/status-options
     *
     * @return [{status, statusName}]
     */
    @GetMapping("/status-options")
    public List<Map<String, Object>> statusOptions() {
        return repairService.listStatusOptions();
    }
}
