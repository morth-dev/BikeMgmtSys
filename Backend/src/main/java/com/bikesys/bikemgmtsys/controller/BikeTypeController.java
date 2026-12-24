package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.TypeCountVO;
import com.bikesys.bikemgmtsys.entity.BikeType;
import com.bikesys.bikemgmtsys.service.BikeTypeService;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 车辆类型管理接口层
 * <p>
 * 对应前端「车辆管理 / 车辆类型」页（bike/type）。
 * 只做 HTTP 转发与参数接收，业务规则与校验全部收敛在 {@link BikeTypeService}；
 * 校验失败由 Service 抛业务异常，经 GlobalExceptionHandler 统一转 {code, message}。
 * <p>
 * 说明：车辆侧只需类型下拉的场景走 GET /api/bike/types，
 * 本控制器负责类型的增删改与统计。
 */
@RestController
@RequestMapping("/api/bike-type")
// 解决前端跨域问题（与 UserController / BikeController 保持一致）
@CrossOrigin(origins = "http://localhost:5173")
public class BikeTypeController {

    private final BikeTypeService bikeTypeService;

    public BikeTypeController(BikeTypeService bikeTypeService) {
        this.bikeTypeService = bikeTypeService;
    }

    /**
     * 类型列表（类型管理页表格数据源）
     * GET /api/bike-type
     *
     * @return 按 id 升序的全部类型
     */
    @GetMapping
    public List<BikeType> list() {
        return bikeTypeService.listTypes();
    }

    /**
     * 按类型统计车辆数（类型管理页「车辆数」列）
     * GET /api/bike-type/stats
     *
     * @return 每个类型一条 {typeId, typeName, total}，无车的类型 total=0
     */
    @GetMapping("/stats")
    public List<TypeCountVO> stats() {
        return bikeTypeService.countGroupByType();
    }

    /**
     * 新增类型
     * POST /api/bike-type
     *
     * @param type 类型数据（name 必填且唯一）
     * @return 新增后的类型
     */
    @PostMapping
    public BikeType add(@RequestBody BikeType type) {
        return bikeTypeService.addType(type);
    }

    /**
     * 编辑类型
     * PUT /api/bike-type/{id}
     *
     * @param id   类型ID
     * @param type 新数据（name 必填且唯一）
     * @return 修改后的类型
     */
    @PutMapping("/{id}")
    public BikeType update(@PathVariable Long id, @RequestBody BikeType type) {
        return bikeTypeService.updateType(id, type);
    }

    /**
     * 删除类型
     * DELETE /api/bike-type/{id}
     * 该类型下仍有车辆时拒绝删除（业务异常 400）
     *
     * @param id 类型ID
     */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        bikeTypeService.deleteType(id);
    }
}
