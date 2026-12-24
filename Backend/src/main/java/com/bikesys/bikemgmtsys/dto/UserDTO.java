package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.User;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统用户展示对象
 * <p>
 * 刻意**不包含 password 字段**。
 * <p>
 * 虽然 {@link User#getPassword()} 已标注 @JsonProperty(WRITE_ONLY) 可防序列化，
 * 这里仍然单独用 DTO 再兜一层，原因是：列表/详情接口若日后有人改为
 * 直接返回实体，或加了新的序列化配置，密码就可能被带出去。
 * DTO 里根本没有这个字段，从类型层面就不存在泄露可能。
 */
@Data
public class UserDTO {

    /** 用户ID */
    private Long id;

    /** 用户名 */
    private String username;

    /** 真实姓名 */
    private String realName;

    /** 联系电话 */
    private String phone;

    /** 角色码（ADMIN/STAFF） */
    private String role;

    /** 角色名称 */
    private String roleName;

    /** 状态码（1启用 0禁用） */
    private Integer status;

    /** 状态名称 */
    private String statusName;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /**
     * 由实体装配展示对象（不含密码）
     *
     * @param user       用户实体
     * @param roleName   角色名称
     * @param statusName 状态名称
     * @return 用户展示对象
     */
    public static UserDTO of(User user, String roleName, String statusName) {
        UserDTO dto = new UserDTO();
        dto.setId(user.getId());
        dto.setUsername(user.getUsername());
        dto.setRealName(user.getRealName());
        dto.setPhone(user.getPhone());
        dto.setRole(user.getRole());
        dto.setRoleName(roleName);
        dto.setStatus(user.getStatus());
        dto.setStatusName(statusName);
        dto.setCreatedAt(user.getCreatedAt());
        return dto;
    }
}
