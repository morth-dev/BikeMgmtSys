package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.Member;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 会员展示对象
 * <p>
 * 用 DTO 而非直接返回 {@link Member} 实体的原因：把性别/等级/状态这类
 * 数字与英文码在服务端翻成中文，前端多个页面（会员列表、租借选人、报表）
 * 就不必各自维护一份字典，避免同一码值在不同页面翻译不一致。
 */
@Data
public class MemberDTO {

    /** 会员ID */
    private Long id;

    /** 会员姓名 */
    private String name;

    /** 手机号 */
    private String phone;

    /** 身份证号 */
    private String idCard;

    /** 性别码（0未知 1男 2女） */
    private Integer gender;

    /** 性别名称 */
    private String genderName;

    /** 押金余额（元） */
    private BigDecimal deposit;

    /** 等级码（NORMAL/SILVER/GOLD） */
    private String level;

    /** 等级名称 */
    private String levelName;

    /** 累计消费金额（元） */
    private BigDecimal totalSpent;

    /** 状态码（1正常 0停用） */
    private Integer status;

    /** 状态名称 */
    private String statusName;

    /** 入会日期 */
    private LocalDate joinDate;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /**
     * 由实体装配展示对象
     *
     * @param member      会员实体
     * @param genderName  性别名称
     * @param levelName   等级名称
     * @param statusName  状态名称
     * @return 会员展示对象
     */
    public static MemberDTO of(Member member, String genderName, String levelName, String statusName) {
        MemberDTO dto = new MemberDTO();
        dto.setId(member.getId());
        dto.setName(member.getName());
        dto.setPhone(member.getPhone());
        dto.setIdCard(member.getIdCard());
        dto.setGender(member.getGender());
        dto.setGenderName(genderName);
        dto.setDeposit(member.getDeposit());
        dto.setLevel(member.getLevel());
        dto.setLevelName(levelName);
        dto.setTotalSpent(member.getTotalSpent());
        dto.setStatus(member.getStatus());
        dto.setStatusName(statusName);
        dto.setJoinDate(member.getJoinDate());
        dto.setRemark(member.getRemark());
        dto.setCreatedAt(member.getCreatedAt());
        return dto;
    }
}
