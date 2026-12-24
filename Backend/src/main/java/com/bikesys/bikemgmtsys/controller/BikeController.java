package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.BikeDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.StatusCountVO;
import com.bikesys.bikemgmtsys.dto.TypeCountVO;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.BikeType;
import com.bikesys.bikemgmtsys.service.BikeService;
import com.bikesys.bikemgmtsys.service.BikeTypeService;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 车辆管理接口层
 * <p>
 * 只做 HTTP 转发与参数接收，业务规则与校验全部收敛在 {@link BikeService}；
 * 校验失败由 Service 抛业务异常，经 GlobalExceptionHandler 统一转 {code, message}。
 */
@RestController
@RequestMapping("/api/bike")
// 解决前端跨域问题（与 UserController 保持一致）
@CrossOrigin(origins = "http://localhost:5173")
public class BikeController {

    private final BikeService bikeService;
    private final BikeTypeService bikeTypeService;

    public BikeController(BikeService bikeService, BikeTypeService bikeTypeService) {
        this.bikeService = bikeService;
        this.bikeTypeService = bikeTypeService;
    }

    /**
     * 车辆分页 + 多条件查询
     * GET /api/bike/page?page=1&size=10&bikeNo=&typeId=&status=&brand=
     *
     * @param page   页码，从 1 开始
     * @param size   每页条数
     * @param bikeNo 车辆编号（模糊）
     * @param typeId 车辆类型ID（精确）
     * @param status 车辆状态（精确）
     * @param brand  品牌（模糊）
     * @return {list, total, page, size, pages}
     */
    @GetMapping("/page")
    public PageResult<BikeDTO> page(@RequestParam(defaultValue = "1") Integer page,
                                    @RequestParam(defaultValue = "10") Integer size,
                                    @RequestParam(required = false) String bikeNo,
                                    @RequestParam(required = false) Long typeId,
                                    @RequestParam(required = false) Integer status,
                                    @RequestParam(required = false) String brand) {
        return bikeService.pageBikes(page, size, bikeNo, typeId, status, brand);
    }

    /**
     * 车辆详情
     * GET /api/bike/{id}
     *
     * @param id 车辆ID
     * @return 车辆详情（含类型名称）
     */
    @GetMapping("/{id}")
    public BikeDTO detail(@PathVariable Long id) {
        return bikeService.getBikeById(id);
    }

    /**
     * 车辆入库（新增）
     * POST /api/bike
     *
     * @param bike 车辆数据（bikeNo、typeId 必填）
     * @return 入库后的车辆
     */
    @PostMapping
    public Bike add(@RequestBody Bike bike) {
        return bikeService.addBike(bike);
    }

    /**
     * 批量车辆入库
     * POST /api/bike/batch
     * 整批事务：任意一条校验失败则全部回滚
     *
     * @param bikes 车辆列表
     * @return {successCount: 成功入库数量}
     */
    @PostMapping("/batch")
    public Map<String, Object> batchAdd(@RequestBody List<Bike> bikes) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("successCount", bikeService.batchAddBike(bikes));
        return result;
    }

    /**
     * 编辑车辆信息
     * PUT /api/bike/{id}
     *
     * @param id   车辆ID
     * @param bike 新数据
     * @return 修改后的车辆（含类型名称）
     */
    @PutMapping("/{id}")
    public BikeDTO update(@PathVariable Long id, @RequestBody Bike bike) {
        return bikeService.updateBike(id, bike);
    }

    /**
     * 删除车辆（仅空闲可租/维修中可删）
     * DELETE /api/bike/{id}
     *
     * @param id 车辆ID
     */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        bikeService.deleteBike(id);
    }

    /**
     * 状态流转
     * PUT /api/bike/{id}/status   请求体 {"status": 1}
     *
     * @param id   车辆ID
     * @param body 仅取其中的 status 值
     * @return 流转后的车辆（含类型名称）
     */
    @PutMapping("/{id}/status")
    public BikeDTO changeStatus(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        return bikeService.changeStatus(id, body.get("status"));
    }

    /**
     * 地图查看页数据源：全部已上报经纬度的车辆
     * GET /api/bike/map
     *
     * @return 带坐标的车辆列表（含类型名称）；lat/lng 为空的车不在其中
     */
    @GetMapping("/map")
    public List<BikeDTO> map() {
        return bikeService.listMapBikes();
    }

    /**
     * 车辆类型下拉数据源
     * GET /api/bike/types
     * 车辆列表搜索栏/表单下拉只需类型列表；类型的增删改在 /api/bike-type 下。
     *
     * @return 全部车辆类型
     */
    @GetMapping("/types")
    public List<BikeType> types() {
        return bikeTypeService.listTypes();
    }

    /**
     * 可租车辆列表（快捷租车页「选择车辆」下拉的数据源）
     * GET /api/bike/available
     *
     * @return 全部 status=0 的车辆（含类型名称）
     */
    @GetMapping("/available")
    public List<BikeDTO> available() {
        return bikeService.listAvailableBikes();
    }

    /**
     * 状态分布统计（工作台「车辆使用状态分布」图表）
     * GET /api/bike/stats/dist
     *
     * @return {total: 车辆总数, available: 可租车辆数, items: [{status, statusName, total} × 4]}
     */
    @GetMapping("/stats/dist")
    public Map<String, Object> statsDist() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", bikeService.countAll());
        result.put("available", bikeService.countByStatus(0));
        result.put("items", bikeService.countByStatusGroup());
        return result;
    }

    /**
     * 按类型统计车辆数（类型管理页展示）
     * GET /api/bike/stats/type
     *
     * @return 每个类型一条 {typeId, typeName, total}，无车的类型 total=0
     */
    @GetMapping("/stats/type")
    public List<TypeCountVO> statsType() {
        return bikeTypeService.countGroupByType();
    }
}
