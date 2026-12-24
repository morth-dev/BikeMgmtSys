package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

/**
 * 系统用户数据访问层
 * <p>
 * 相比原先只有 findByUsername/existsByUsername 的版本，补充了：
 * - JpaSpecificationExecutor：支持用户名/姓名/角色/状态的动态条件分页查询；
 * - 统计方法：用于「最后一名管理员」保护、状态计数等业务校验。
 */
public interface UserRepository extends JpaRepository<User, Long>, JpaSpecificationExecutor<User> {

    /**
     * 根据用户名查询用户（登录使用）
     *
     * @param username 用户名
     * @return 用户（可能为空）
     */
    Optional<User> findByUsername(String username);

    /**
     * 判断用户名是否已经存在（注册/新增用户时校验）
     *
     * @param username 用户名
     * @return true=已存在
     */
    boolean existsByUsername(String username);

    /**
     * 判断除指定 ID 外是否还有其他同名用户（编辑时排除自身）
     *
     * @param username 用户名
     * @param id       要排除的用户 ID
     * @return true=存在其它同名用户
     */
    boolean existsByUsernameAndIdNot(String username, Long id);

    /**
     * 按角色统计用户数
     * 用于「系统不能一个管理员都不剩」的保护：禁用/删除/降级管理员前先看剩余数量。
     *
     * @param role 角色（ADMIN / STAFF）
     * @return 该角色的用户数
     */
    long countByRole(String role);

    /**
     * 统计指定状态下的用户数（按角色）
     * 保护逻辑需排除已禁用账号：只剩一个管理员但它已被禁用，等于没有管理员。
     *
     * @param role   角色
     * @param status 状态
     * @return 数量
     */
    long countByRoleAndStatus(String role, Integer status);

    /**
     * 按 ID 集合批量查询（列表装配关联信息时避免逐条查询）
     *
     * @param ids ID 集合
     * @return 用户列表
     */
    List<User> findByIdIn(List<Long> ids);
}
