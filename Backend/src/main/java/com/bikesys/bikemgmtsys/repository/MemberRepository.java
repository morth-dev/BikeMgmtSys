package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.Member;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

/**
 * 会员数据访问层
 */
public interface MemberRepository extends JpaRepository<Member, Long>, JpaSpecificationExecutor<Member> {

    /**
     * 判断手机号是否已存在（新增会员时校验）
     * 手机号是会员的唯一业务标识，同一手机号不允许重复办卡。
     *
     * @param phone 手机号
     * @return true=已存在
     */
    boolean existsByPhone(String phone);

    /**
     * 判断除指定 ID 外是否还有其他会员使用该手机号（编辑时排除自身）
     *
     * @param phone 手机号
     * @param id    要排除的会员 ID
     * @return true=存在其它会员
     */
    boolean existsByPhoneAndIdNot(String phone, Long id);

    /**
     * 判断身份证号是否已存在
     * 身份证号可空，故调用前需先判空。
     *
     * @param idCard 身份证号
     * @return true=已存在
     */
    boolean existsByIdCard(String idCard);

    /**
     * 判断除指定 ID 外是否还有其他会员使用该身份证号
     *
     * @param idCard 身份证号
     * @param id     要排除的会员 ID
     * @return true=存在其它会员
     */
    boolean existsByIdCardAndIdNot(String idCard, Long id);

    /**
     * 按手机号查会员
     *
     * @param phone 手机号
     * @return 会员（可能为空）
     */
    Optional<Member> findByPhone(String phone);

    /**
     * 按姓名模糊查询会员（跨表过滤用）
     * <p>
     * 租借记录列表支持「按会员姓名搜索」，但姓名不在 rent_record 表上。
     * 早期实现是把整张会员表 findAll() 拉到内存再过滤，会员上千条后
     * 每次翻页都要全表加载，性能随数据量线性变差。
     * 改为交给数据库做 LIKE 过滤，只回传命中的 ID 集合。
     *
     * @param name 姓名关键词
     * @return 匹配的会员列表
     */
    List<Member> findByNameContaining(String name);

    /**
     * 按手机号模糊查询会员（跨表过滤用，前台常用手机号找单）
     *
     * @param phone 手机号关键词
     * @return 匹配的会员列表
     */
    List<Member> findByPhoneContaining(String phone);

    /**
     * 按状态统计会员数（首页统计、状态分布用）
     *
     * @param status 状态
     * @return 数量
     */
    long countByStatus(Integer status);

    /**
     * 按等级统计会员数（等级分布用）
     *
     * @param level 等级
     * @return 数量
     */
    long countByLevel(String level);
}
