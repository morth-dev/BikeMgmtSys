package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.MemberDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.entity.Member;
import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.MemberRepository;
import com.bikesys.bikemgmtsys.repository.RentRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 会员业务层
 * <p>
 * 归属「用户管理 → 会员管理」页（user/member），负责会员档案的增删改查与等级评定。
 * <p>
 * 会员是**租车客户**，与 {@link UserService} 管理的「系统用户」（能登录后台的人）
 * 是两套完全不同的主体，故分表存储、分 Service 管理。
 * <p>
 * 与租借模块的约定：会员等级由「累计消费金额」自动评定（{@link #evaluateLevel}），
 * 租借模块在归还结算累加 total_spent 后调用本方法重新评级，
 * 确保等级不会因为只改数字而忘记同步。
 */
@Service
public class MemberService {

    /** 等级字典：NORMAL=普通 SILVER=银卡 GOLD=金卡（与前端、member.sql 保持一致） */
    private static final Map<String, String> LEVEL_NAMES = new LinkedHashMap<>() {{
        put(Member.LEVEL_NORMAL, "普通会员");
        put(Member.LEVEL_SILVER, "银卡会员");
        put(Member.LEVEL_GOLD, "金卡会员");
    }};

    /** 性别字典：0=未知 1=男 2=女 */
    private static final Map<Integer, String> GENDER_NAMES = Map.of(
            Member.GENDER_UNKNOWN, "未知",
            Member.GENDER_MALE, "男",
            Member.GENDER_FEMALE, "女"
    );

    /** 状态字典：1=正常 0=停用 */
    private static final Map<Integer, String> STATUS_NAMES = Map.of(
            Member.STATUS_NORMAL, "正常",
            Member.STATUS_DISABLED, "停用"
    );

    /**
     * 等级评定阈值（累计消费金额，单位：元）—— 已改为从 system_config 读取
     * <p>
     * 读取失败（配置项被删/从未初始化）时回退到 DEFAULT_* 常量，
     * 保证「缺一条配置」不会导致会员列表打不开。
     * 常量本身仍保留，作为兜底语义的单一出处。
     */
    private static final BigDecimal DEFAULT_GOLD_THRESHOLD =
            SystemConfig.DEFAULT_GOLD_THRESHOLD;
    private static final BigDecimal DEFAULT_SILVER_THRESHOLD =
            SystemConfig.DEFAULT_SILVER_THRESHOLD;

    /** 分页参数上限：防止前端传入过大 size 拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 姓名长度上限，与 member.sql 中 name VARCHAR(50) 保持一致 */
    private static final int MAX_NAME_LENGTH = 50;

    /** 手机号长度上限，与 member.sql 中 phone VARCHAR(20) 保持一致 */
    private static final int MAX_PHONE_LENGTH = 20;

    /** 身份证号长度上限，与 member.sql 中 id_card VARCHAR(20) 保持一致 */
    private static final int MAX_ID_CARD_LENGTH = 20;

    /** 备注长度上限，与 member.sql 中 remark VARCHAR(255) 保持一致 */
    private static final int MAX_REMARK_LENGTH = 255;

    /** 手机号格式：11 位数字，1 开头、第二位 3-9 */
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    /**
     * 身份证号格式：18 位（17 位数字 + 末位数字或 X）
     * 只做基本格式校验，不校验校验位与生日合法性 —— 前台录入时门禁足够。
     */
    private static final Pattern ID_CARD_PATTERN = Pattern.compile("^\\d{17}[\\dXx]$");

    private final MemberRepository memberRepository;

    private final RentRepository rentRepository;

    private final SystemConfigService configService;

    public MemberService(MemberRepository memberRepository,
                         RentRepository rentRepository,
                         SystemConfigService configService) {
        this.memberRepository = memberRepository;
        this.rentRepository = rentRepository;
        this.configService = configService;
    }

    // ==================================================================
    // 一、查 —— 分页与详情
    // ==================================================================

    /**
     * 会员分页查询
     *
     * @param page   页码（从 1 开始）
     * @param size   每页条数
     * @param keyword 关键字（姓名 / 手机号 / 身份证号，模糊三选一命中，可空）
     * @param level  等级（精确，可空）
     * @param status 状态（精确，可空）
     * @return 分页结果
     */
    public PageResult<MemberDTO> pageMembers(int page, int size, String keyword,
                                             String level, Integer status) {
        Pageable pageable = buildPageable(page, size);

        Specification<Member> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(keyword)) {
                // 一个输入框同时匹配三个字段：前台找人不确定客户当时留的是哪个信息
                String like = "%" + keyword.trim() + "%";
                predicates.add(cb.or(
                        cb.like(root.get("name"), like),
                        cb.like(root.get("phone"), like),
                        cb.like(root.get("idCard"), like)
                ));
            }
            if (StringUtils.hasText(level)) {
                predicates.add(cb.equal(root.get("level"), level.trim().toUpperCase()));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Member> result = memberRepository.findAll(spec, pageable);
        return PageResult.of(result, this::toDTO);
    }

    /**
     * 会员详情
     *
     * @param id 会员 ID
     * @return 会员展示对象
     */
    public MemberDTO getMember(Long id) {
        return toDTO(requireMember(id));
    }

    /**
     * 全部正常状态会员（供租借模块选择租车人）
     *
     * @return 按 id 倒序的会员列表
     */
    public List<MemberDTO> listActiveMembers() {
        return memberRepository.findAll(
                        (Specification<Member>) (root, query, cb) ->
                                cb.equal(root.get("status"), Member.STATUS_NORMAL),
                        Sort.by(Sort.Direction.DESC, "id"))
                .stream()
                .map(this::toDTO)
                .toList();
    }

    // ==================================================================
    // 二、字典（前端下拉数据源）
    // ==================================================================

    /**
     * 等级字典
     *
     * @return [{level, levelName}]
     */
    public List<Map<String, String>> listLevelOptions() {
        return LEVEL_NAMES.entrySet().stream()
                .map(e -> Map.of("level", e.getKey(), "levelName", e.getValue()))
                .toList();
    }

    /**
     * 性别字典
     *
     * @return [{gender, genderName}]
     */
    public List<Map<String, Object>> listGenderOptions() {
        return List.of(
                Map.of("gender", Member.GENDER_UNKNOWN, "genderName", GENDER_NAMES.get(Member.GENDER_UNKNOWN)),
                Map.of("gender", Member.GENDER_MALE, "genderName", GENDER_NAMES.get(Member.GENDER_MALE)),
                Map.of("gender", Member.GENDER_FEMALE, "genderName", GENDER_NAMES.get(Member.GENDER_FEMALE))
        );
    }

    /**
     * 状态字典
     *
     * @return [{status, statusName}]
     */
    public List<Map<String, Object>> listStatusOptions() {
        return List.of(
                Map.of("status", Member.STATUS_NORMAL, "statusName", STATUS_NAMES.get(Member.STATUS_NORMAL)),
                Map.of("status", Member.STATUS_DISABLED, "statusName", STATUS_NAMES.get(Member.STATUS_DISABLED))
        );
    }

    /**
     * 会员统计（顶部统计条）
     *
     * @return {total, normal, disabled, gold, silver, normalLevel}
     */
    public Map<String, Object> stats() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", memberRepository.count());
        result.put("normal", memberRepository.countByStatus(Member.STATUS_NORMAL));
        result.put("disabled", memberRepository.countByStatus(Member.STATUS_DISABLED));
        result.put("gold", memberRepository.countByLevel(Member.LEVEL_GOLD));
        result.put("silver", memberRepository.countByLevel(Member.LEVEL_SILVER));
        result.put("normalLevel", memberRepository.countByLevel(Member.LEVEL_NORMAL));
        return result;
    }

    // ==================================================================
    // 三、增
    // ==================================================================

    /**
     * 新增会员
     *
     * @param member 会员信息
     * @return 新建会员展示对象
     */
    @Transactional
    public MemberDTO addMember(Member member) {
        String name = requireText(member.getName(), MAX_NAME_LENGTH, "会员姓名");
        String phone = requirePhone(member.getPhone());

        if (memberRepository.existsByPhone(phone)) {
            throw new BizException("该手机号已登记为会员：" + phone);
        }

        String idCard = normalizeIdCard(member.getIdCard());
        if (idCard != null && memberRepository.existsByIdCard(idCard)) {
            throw new BizException("该身份证号已登记为会员");
        }

        Member entity = new Member();
        entity.setName(name);
        entity.setPhone(phone);
        entity.setIdCard(idCard);
        entity.setGender(normalizeGender(member.getGender()));
        // 押金与累计消费不允许通过新增接口直接指定：
        // 押金是租借时收退的资金流水结果，累计消费是租借累计，凭空填写会让账目对不上
        entity.setDeposit(BigDecimal.ZERO);
        entity.setTotalSpent(BigDecimal.ZERO);
        // 等级走 evaluateLevel 统一入口，而不是写死 NORMAL：
        // 新会员 totalSpent=0，在默认门槛(500/1000)下结果同样是 NORMAL，
        // 因此写死常量在默认配置下「看不出问题」——
        // 但一旦管理员把银卡门槛调低到 0，写死就会让新会员停在普通会员，
        // 而修改消费后再重评却变成银卡，同一份数据出现两种结论。
        // 等级只能有一处判定逻辑。
        entity.setLevel(evaluateLevel(BigDecimal.ZERO));
        entity.setStatus(Member.STATUS_NORMAL);
        entity.setJoinDate(member.getJoinDate() != null ? member.getJoinDate() : LocalDate.now());
        entity.setRemark(normalizeNullable(member.getRemark(), MAX_REMARK_LENGTH, "备注"));

        return toDTO(memberRepository.save(entity));
    }

    // ==================================================================
    // 四、改
    // ==================================================================

    /**
     * 编辑会员档案
     * <p>
     * 不接受直接改押金 / 累计消费 / 等级：这三项是业务结果而非手填字段，
     * 由租借模块的收退押金与归还结算驱动，否则统计数据将失去可信度。
     *
     * @param id   会员 ID
     * @param form 待更新字段
     * @return 更新后的展示对象
     */
    @Transactional
    public MemberDTO updateMember(Long id, Member form) {
        Member dbMember = requireMember(id);

        if (StringUtils.hasText(form.getName())) {
            dbMember.setName(requireText(form.getName(), MAX_NAME_LENGTH, "会员姓名"));
        }

        if (StringUtils.hasText(form.getPhone())) {
            String phone = requirePhone(form.getPhone());
            if (memberRepository.existsByPhoneAndIdNot(phone, id)) {
                throw new BizException("该手机号已被其它会员使用：" + phone);
            }
            dbMember.setPhone(phone);
        }

        if (form.getIdCard() != null) {
            String idCard = normalizeIdCard(form.getIdCard());
            if (idCard != null && memberRepository.existsByIdCardAndIdNot(idCard, id)) {
                throw new BizException("该身份证号已被其它会员使用");
            }
            dbMember.setIdCard(idCard);
        }

        if (form.getGender() != null) {
            dbMember.setGender(normalizeGender(form.getGender()));
        }
        if (form.getRemark() != null) {
            dbMember.setRemark(normalizeNullable(form.getRemark(), MAX_REMARK_LENGTH, "备注"));
        }

        return toDTO(memberRepository.save(dbMember));
    }

    /**
     * 切换会员状态（正常 / 停用）
     *
     * @param id     会员 ID
     * @param status 目标状态（1正常 0停用）
     * @return 更新后的展示对象
     */
    @Transactional
    public MemberDTO changeStatus(Long id, Integer status) {
        Member dbMember = requireMember(id);
        if (status == null || (status != Member.STATUS_NORMAL && status != Member.STATUS_DISABLED)) {
            throw new BizException("状态只能是 1（正常）或 0（停用）");
        }
        dbMember.setStatus(status);
        return toDTO(memberRepository.save(dbMember));
    }

    /**
     * 调整会员押金（收 / 退）
     * <p>
     * 供租借模块调用。用「增量」而非「覆盖」语义：
     * 覆盖式写入会让并发的两笔收退押金互相覆盖，增量则天然可累加。
     *
     * @param id      会员 ID
     * @param delta   变动金额（正数收取、负数退还）
     * @param member  会员实体（内部使用，避免重复查询）
     */
    @Transactional
    public void adjustDeposit(Member member, BigDecimal delta) {
        if (delta == null || delta.signum() == 0) {
            return;
        }
        BigDecimal newDeposit = member.getDeposit().add(delta);
        if (newDeposit.signum() < 0) {
            throw new BizException("押金余额不足，无法退还：当前余额 " + member.getDeposit());
        }
        member.setDeposit(newDeposit);
        memberRepository.save(member);
    }

    /**
     * 累加累计消费并重新评定等级
     * <p>
     * 供租借模块在归还结算时调用。金额与等级必须在同一处更新，
     * 否则容易出现「消费涨了但等级没动」的不一致。
     *
     * @param member 会员实体
     * @param amount 本次消费金额（正数）
     * @return 更新后的展示对象
     */
    @Transactional
    public MemberDTO accumulateSpent(Member member, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            return toDTO(member);
        }
        BigDecimal total = member.getTotalSpent().add(amount);
        member.setTotalSpent(total);
        member.setLevel(evaluateLevel(total));
        return toDTO(memberRepository.save(member));
    }

    /**
     * 按累计消费金额评定等级
     * <p>
     * 阈值实时从 system_config 读取（SystemConfigService 内部有缓存，
     * 读取只是一次 Map 查找），因此管理员在设置页调高门槛后，
     * 下一次结算即按新门槛评级，无需重启。
     *
     * @param totalSpent 累计消费金额
     * @return 等级码
     */
    public String evaluateLevel(BigDecimal totalSpent) {
        if (totalSpent == null) {
            return Member.LEVEL_NORMAL;
        }
        BigDecimal goldThreshold = configService.getDecimal(
                SystemConfig.KEY_MEMBER_GOLD_THRESHOLD, DEFAULT_GOLD_THRESHOLD);
        BigDecimal silverThreshold = configService.getDecimal(
                SystemConfig.KEY_MEMBER_SILVER_THRESHOLD, DEFAULT_SILVER_THRESHOLD);

        // 防御：若配置被改成「银卡门槛高于金卡门槛」，先达到较高的金卡门槛
        // 才能拿到等级，否则会出现「累计 600 元评为银卡、800 元仍是银卡」
        // 这类看似正常实则错乱的数据。此处按「就高不就低」使用，
        // 同时设置页已强制校验两者大小关系。
        if (totalSpent.compareTo(goldThreshold) >= 0) {
            return Member.LEVEL_GOLD;
        }
        if (totalSpent.compareTo(silverThreshold) >= 0) {
            return Member.LEVEL_SILVER;
        }
        return Member.LEVEL_NORMAL;
    }

    // ==================================================================
    // 五、删
    // ==================================================================

    /**
     * 删除会员
     * <p>
     * <b>有租借记录的会员一律不允许删除，只能停用。</b>
     * <p>
     * 本项目实体间不做 JPA 关联映射（只存 member_id 外键值），
     * 因此 {@code ddl-auto=update} 自动建表时<b>不会生成外键约束</b>，
     * 删除有历史记录的会员在数据库层不会被拦住。一旦删掉：
     * <ul>
     *   <li>历史租借单上的 member_id 指向不存在的会员，列表里「会员姓名」全变空，
     *       前台拿着一张单却不知道是谁租的；</li>
     *   <li>该会员贡献过的营业收入仍计入总额，却再也无法归因到具体客户，
     *       会员消费额与等级评定也随之失去依据；</li>
     *   <li>到期提醒、催还等后续动作根本没有联系人可找。</li>
     * </ul>
     * 特别注意：早前的 db/member.sql 里写了外键，看起来「数据库会拦」，
     * 但那份脚本只是参考文件，不参与自动执行 —— 不能依赖它。
     * <p>
     * 因此改用「停用」保留历史：停用后的会员无法办理新租借
     * （见 RentService.rent 的状态校验），但历史数据完整可查。
     *
     * @param id 会员 ID
     */
    @Transactional
    public void deleteMember(Long id) {
        Member member = requireMember(id);

        long rentCount = rentRepository.countByMemberId(id);
        if (rentCount > 0) {
            throw new BizException(String.format(
                    "「%s」已有 %d 条租借记录，删除会导致历史账单失去归属，无法删除；"
                            + "如不再为其办理租借，请将该会员「停用」",
                    member.getName(), rentCount));
        }

        memberRepository.delete(member);
    }

    // ==================================================================
    // 六、内部工具
    // ==================================================================

    /**
     * 取会员，不存在则 404
     *
     * @param id 会员 ID
     * @return 会员实体
     */
    public Member requireMember(Long id) {
        return memberRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("会员不存在或已被删除"));
    }

    /**
     * 必填文本校验
     *
     * @param value     原值
     * @param maxLength 最大长度
     * @param fieldName 字段中文名
     * @return 去空格后的值
     */
    private String requireText(String value, int maxLength, String fieldName) {
        if (!StringUtils.hasText(value)) {
            throw new BizException("请输入" + fieldName);
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(fieldName + "不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /**
     * 手机号校验（必填 + 格式）
     *
     * @param phone 手机号
     * @return 去空格后的手机号
     */
    private String requirePhone(String phone) {
        String value = requireText(phone, MAX_PHONE_LENGTH, "手机号");
        if (!PHONE_PATTERN.matcher(value).matches()) {
            throw new BizException("手机号格式不正确，应为 11 位数字");
        }
        return value;
    }

    /**
     * 身份证号归一化（可空 + 格式校验）
     *
     * @param idCard 身份证号
     * @return 归一化后的身份证号（未填写返回 null）
     */
    private String normalizeIdCard(String idCard) {
        if (!StringUtils.hasText(idCard)) {
            return null;
        }
        String value = idCard.trim().toUpperCase();
        if (value.length() > MAX_ID_CARD_LENGTH) {
            throw new BizException("身份证号不能超过 " + MAX_ID_CARD_LENGTH + " 个字符");
        }
        if (!ID_CARD_PATTERN.matcher(value).matches()) {
            throw new BizException("身份证号格式不正确，应为 18 位");
        }
        return value;
    }

    /**
     * 性别归一化
     *
     * @param gender 性别码
     * @return 合法性别码
     */
    private int normalizeGender(Integer gender) {
        if (gender == null) {
            return Member.GENDER_UNKNOWN;
        }
        if (!GENDER_NAMES.containsKey(gender)) {
            throw new BizException("性别只能是 0（未知）/ 1（男）/ 2（女）");
        }
        return gender;
    }

    /**
     * 可空文本归一化：空串转 null，并校验长度
     *
     * @param value     原值
     * @param maxLength 最大长度
     * @param fieldName 字段中文名
     * @return 归一化后的值
     */
    private String normalizeNullable(String value, int maxLength, String fieldName) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(fieldName + "不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /**
     * 构建分页参数并纠正非法输入
     *
     * @param page 页码（从 1 开始）
     * @param size 每页条数
     * @return 分页参数（按 id 倒序，新会员在前）
     */
    private Pageable buildPageable(int page, int size) {
        int safePage = Math.max(page, 1) - 1;
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "id"));
    }

    /**
     * 实体 → 展示对象
     *
     * @param member 会员实体
     * @return 展示对象
     */
    private MemberDTO toDTO(Member member) {
        String genderName = GENDER_NAMES.getOrDefault(member.getGender(), "未知");
        String levelName = LEVEL_NAMES.getOrDefault(member.getLevel(), member.getLevel());
        String statusName = STATUS_NAMES.getOrDefault(member.getStatus(), "未知");
        return MemberDTO.of(member, genderName, levelName, statusName);
    }
}
