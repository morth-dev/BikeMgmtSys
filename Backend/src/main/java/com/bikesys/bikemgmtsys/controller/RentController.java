package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.RentDTO;
import com.bikesys.bikemgmtsys.dto.RentPreviewDTO;
import com.bikesys.bikemgmtsys.entity.RentRecord;
import com.bikesys.bikemgmtsys.service.RentService;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 租借与归还接口
 * <p>
 * 路径用 {@code /api/rent}（命名资源而非页面）：租借记录与归还管理是同一份数据的
 * 两种视角，没必要拆成两个控制器。
 * <p>
 * 关于「删除」：本模块<b>不提供删除接口</b>。
 * 租借记录是账目凭证，删除会让收入统计与会员消费额失去依据；
 * 误开单据请用「取消」（记录保留、标记为已取消、不产生费用）。
 * 这与维修模块（有 DELETE）的差异是刻意的。
 */
@RestController
@RequestMapping("/api/rent")
@CrossOrigin(origins = "http://localhost:5173")
public class RentController {

    private final RentService rentService;

    public RentController(RentService rentService) {
        this.rentService = rentService;
    }

    // ==================================================================
    // 一、查
    // ==================================================================

    /**
     * 租借记录分页查询
     *
     * @param page        页码，从 1 开始
     * @param size        每页条数（上限 100）
     * @param rentNo      租借单号，模糊匹配
     * @param memberName  会员姓名，模糊匹配
     * @param bikeNo      车辆编号，模糊匹配
     * @param status      状态：0租借中 1已归还 2已取消
     * @param overdueOnly 是否只看逾期中的记录
     */
    @GetMapping("/page")
    public PageResult<RentDTO> page(@RequestParam(defaultValue = "1") Integer page,
                                    @RequestParam(defaultValue = "10") Integer size,
                                    @RequestParam(required = false) String rentNo,
                                    @RequestParam(required = false) String memberName,
                                    @RequestParam(required = false) String bikeNo,
                                    @RequestParam(required = false) Integer status,
                                    @RequestParam(required = false) Boolean overdueOnly) {
        return rentService.pageRents(page, size, rentNo, memberName, bikeNo, status, overdueOnly);
    }

    /**
     * 租借记录详情
     */
    @GetMapping("/{id}")
    public RentDTO detail(@PathVariable Long id) {
        return rentService.getRentById(id);
    }

    /**
     * 在借清单（归还管理页数据源）
     * 按应还时间升序，逾期的排在最前
     */
    @GetMapping("/renting")
    public List<RentDTO> renting() {
        return rentService.listRenting();
    }

    /**
     * 某会员的租借履历
     */
    @GetMapping("/member/{memberId}")
    public List<RentDTO> byMember(@PathVariable Long memberId) {
        return rentService.listByMember(memberId);
    }

    /**
     * 某辆车的租借履历
     */
    @GetMapping("/bike/{bikeId}")
    public List<RentDTO> byBike(@PathVariable Long bikeId) {
        return rentService.listByBike(bikeId);
    }

    /**
     * 结算预览：现在归还应收多少钱
     * <p>
     * 供归还对话框实时展示金额，算法与真正的归还结算完全一致。
     */
    @GetMapping("/{id}/preview")
    public RentPreviewDTO preview(@PathVariable Long id) {
        return rentService.previewReturn(id);
    }

    // ==================================================================
    // 二、写
    // ==================================================================

    /**
     * 办理租借
     * 请求体：{ memberId, bikeId, rentHours, remark }
     */
    @PostMapping
    public RentDTO rent(@RequestBody RentRecord form) {
        return rentService.rent(form);
    }

    /**
     * 归还结算
     *
     * @param id         租借记录ID
     * @param waiveFee   人工减免的逾期费金额（可空）
     * @param waiveReason 减免原因（有减免时必填）
     * @param remark     归还备注
     */
    @PutMapping("/{id}/return")
    public RentDTO returnBike(@PathVariable Long id,
                              @RequestParam(required = false) BigDecimal waiveFee,
                              @RequestParam(required = false) String waiveReason,
                              @RequestParam(required = false) String remark) {
        return rentService.returnBike(id, waiveFee, waiveReason, remark);
    }

    /**
     * 续租：延长应还时间
     *
     * @param id    租借记录ID
     * @param hours 延长的小时数
     */
    @PutMapping("/{id}/extend")
    public RentDTO extend(@PathVariable Long id, @RequestParam Integer hours) {
        return rentService.extend(id, hours);
    }

    /**
     * 取消租借（误开单据时使用，不产生费用，押金全额退还）
     *
     * @param id     租借记录ID
     * @param reason 取消原因
     */
    @PutMapping("/{id}/cancel")
    public RentDTO cancel(@PathVariable Long id,
                          @RequestParam(required = false) String reason) {
        return rentService.cancel(id, reason);
    }

    // ==================================================================
    // 三、统计与字典
    // ==================================================================

    /**
     * 租借概览统计（工作台与统计报表共用）
     * 含在借数、逾期数、收入、在借押金以及当前生效的费率
     */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return rentService.stats();
    }

    /**
     * 状态字典：[{status, statusName}]
     */
    @GetMapping("/status-options")
    public List<Map<String, Object>> statusOptions() {
        return rentService.listStatusOptions();
    }
}
