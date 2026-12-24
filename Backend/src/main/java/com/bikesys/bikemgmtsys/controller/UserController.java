package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.UserDTO;
import com.bikesys.bikemgmtsys.entity.User;
import com.bikesys.bikemgmtsys.service.UserService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 系统用户控制器
 * <p>
 * 归属「用户管理 → 系统用户」页（user/system）。
 * <p>
 * /register 与 /login 是既有的对外契约（登录页、注册页在用），保持路径与
 * 请求体结构不变；但**返回体已改为不含密码的 {@link UserDTO}**
 * ——早期版本直接返回 User 实体，会把 BCrypt 哈希带回前端并写入
 * localStorage，属于无谓的凭据暴露。
 */
@RestController
@RequestMapping("/api/user")
// 解决前端跨域问题
@CrossOrigin(origins = "http://localhost:5173")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    // ==================================================================
    // 一、登录与注册（对外既有契约）
    // ==================================================================

    /**
     * 用户注册
     * <p>
     * POST /api/user/register
     *
     * @param user 注册信息（username + password）
     * @return 新用户（不含密码）
     */
    @PostMapping("/register")
    public UserDTO register(@RequestBody User user) {
        return userService.register(user);
    }

    /**
     * 用户登录
     * <p>
     * POST /api/user/login
     *
     * @param user 登录信息（username + password）
     * @return 登录用户（不含密码）
     */
    @PostMapping("/login")
    public UserDTO login(@RequestBody User user) {
        return userService.login(user);
    }

    // ==================================================================
    // 二、系统用户管理（user/system 页）
    // ==================================================================

    /**
     * 系统用户分页查询
     * <p>
     * GET /api/user/page?page=1&size=10&username=&realName=&role=&status=
     *
     * @param page     页码
     * @param size     每页条数
     * @param username 用户名（模糊）
     * @param realName 真实姓名（模糊）
     * @param role     角色（精确）
     * @param status   状态（精确）
     * @return 分页结果
     */
    @GetMapping("/page")
    public PageResult<UserDTO> page(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(defaultValue = "10") int size,
                                    @RequestParam(required = false) String username,
                                    @RequestParam(required = false) String realName,
                                    @RequestParam(required = false) String role,
                                    @RequestParam(required = false) Integer status) {
        return userService.pageUsers(page, size, username, realName, role, status);
    }

    /**
     * 用户详情
     * <p>
     * GET /api/user/{id}
     *
     * @param id 用户 ID
     * @return 用户（不含密码）
     */
    @GetMapping("/{id}")
    public UserDTO detail(@PathVariable Long id) {
        return userService.getUser(id);
    }

    /**
     * 新增系统用户
     * <p>
     * POST /api/user
     *
     * @param user 用户信息（username + password 必填）
     * @return 新用户（不含密码）
     */
    @PostMapping
    public UserDTO add(@RequestBody User user) {
        return userService.addUser(user);
    }

    /**
     * 编辑系统用户
     * <p>
     * PUT /api/user/{id}
     *
     * @param id   用户 ID
     * @param user 待更新字段
     * @return 更新后的用户（不含密码）
     */
    @PutMapping("/{id}")
    public UserDTO update(@PathVariable Long id, @RequestBody User user) {
        return userService.updateUser(id, user);
    }

    /**
     * 重置密码
     * <p>
     * PUT /api/user/{id}/password
     *
     * @param id   用户 ID
     * @param body 请求体，含 password 字段
     * @return 更新后的用户（不含密码）
     */
    @PutMapping("/{id}/password")
    public UserDTO resetPassword(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return userService.resetPassword(id, body.get("password"));
    }

    /**
     * 切换启用 / 禁用
     * <p>
     * PUT /api/user/{id}/status
     *
     * @param id     用户 ID
     * @param status 目标状态（1启用 0禁用）
     * @return 更新后的用户（不含密码）
     */
    @PutMapping("/{id}/status")
    public UserDTO changeStatus(@PathVariable Long id, @RequestParam Integer status) {
        return userService.changeStatus(id, status);
    }

    /**
     * 删除系统用户
     * <p>
     * DELETE /api/user/{id}
     *
     * @param id 用户 ID
     */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        userService.deleteUser(id);
    }

    /**
     * 角色字典（前端下拉数据源）
     * <p>
     * GET /api/user/roles
     *
     * @return [{role, roleName}]
     */
    @GetMapping("/roles")
    public List<Map<String, String>> roles() {
        return userService.listRoleOptions();
    }

    /**
     * 状态字典（前端下拉数据源）
     * <p>
     * GET /api/user/status-options
     *
     * @return [{status, statusName}]
     */
    @GetMapping("/status-options")
    public List<Map<String, Object>> statusOptions() {
        return userService.listStatusOptions();
    }
}
