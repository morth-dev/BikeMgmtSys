package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.MemberDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.entity.Member;
import com.bikesys.bikemgmtsys.service.MemberService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 会员控制器
 * <p>
 * 归属「用户管理 → 会员管理」页（user/member）。
 * 会员是租车客户，与 {@link UserController} 管理的系统用户是不同主体。
 */
@RestController
@RequestMapping("/api/member")
// 解决前端跨域问题
@CrossOrigin(origins = "http://localhost:5173")
public class MemberController {

    private final MemberService memberService;

    public MemberController(MemberService memberService) {
        this.memberService = memberService;
    }

    // ==================================================================
    // 查
    // ==================================================================

    /**
     * 会员分页查询
     * <p>
     * GET /api/member/page?page=1&size=10&keyword=&level=&status=
     *
     * @param page    页码
     * @param size    每页条数
     * @param keyword 关键字（姓名 / 手机号 / 身份证号，模糊）
     * @param level   等级（精确）
     * @param status  状态（精确）
     * @return 分页结果
     */
    @GetMapping("/page")
    public PageResult<MemberDTO> page(@RequestParam(defaultValue = "1") int page,
                                      @RequestParam(defaultValue = "10") int size,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) String level,
                                      @RequestParam(required = false) Integer status) {
        return memberService.pageMembers(page, size, keyword, level, status);
    }

    /**
     * 会员详情
     * <p>
     * GET /api/member/{id}
     *
     * @param id 会员 ID
     * @return 会员展示对象
     */
    @GetMapping("/{id}")
    public MemberDTO detail(@PathVariable Long id) {
        return memberService.getMember(id);
    }

    /**
     * 全部正常状态会员（租借模块选择租车人的下拉数据源）
     * <p>
     * GET /api/member/active
     *
     * @return 会员列表
     */
    @GetMapping("/active")
    public List<MemberDTO> active() {
        return memberService.listActiveMembers();
    }

    /**
     * 会员统计（顶部统计条）
     * <p>
     * GET /api/member/stats
     *
     * @return 各维度计数
     */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return memberService.stats();
    }

    // ==================================================================
    // 增 / 改 / 删
    // ==================================================================

    /**
     * 新增会员
     * <p>
     * POST /api/member
     *
     * @param member 会员信息
     * @return 新建会员展示对象
     */
    @PostMapping
    public MemberDTO add(@RequestBody Member member) {
        return memberService.addMember(member);
    }

    /**
     * 编辑会员档案
     * <p>
     * PUT /api/member/{id}
     *
     * @param id     会员 ID
     * @param member 待更新字段
     * @return 更新后的展示对象
     */
    @PutMapping("/{id}")
    public MemberDTO update(@PathVariable Long id, @RequestBody Member member) {
        return memberService.updateMember(id, member);
    }

    /**
     * 切换会员状态（正常 / 停用）
     * <p>
     * PUT /api/member/{id}/status
     *
     * @param id     会员 ID
     * @param status 目标状态（1正常 0停用）
     * @return 更新后的展示对象
     */
    @PutMapping("/{id}/status")
    public MemberDTO changeStatus(@PathVariable Long id, @RequestParam Integer status) {
        return memberService.changeStatus(id, status);
    }

    /**
     * 删除会员
     * <p>
     * DELETE /api/member/{id}
     *
     * @param id 会员 ID
     */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        memberService.deleteMember(id);
    }

    // ==================================================================
    // 字典
    // ==================================================================

    /**
     * 等级字典
     * <p>
     * GET /api/member/levels
     *
     * @return [{level, levelName}]
     */
    @GetMapping("/levels")
    public List<Map<String, String>> levels() {
        return memberService.listLevelOptions();
    }

    /**
     * 性别字典
     * <p>
     * GET /api/member/genders
     *
     * @return [{gender, genderName}]
     */
    @GetMapping("/genders")
    public List<Map<String, Object>> genders() {
        return memberService.listGenderOptions();
    }

    /**
     * 状态字典
     * <p>
     * GET /api/member/status-options
     *
     * @return [{status, statusName}]
     */
    @GetMapping("/status-options")
    public List<Map<String, Object>> statusOptions() {
        return memberService.listStatusOptions();
    }
}
