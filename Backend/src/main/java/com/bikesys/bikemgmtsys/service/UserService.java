package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.UserDTO;
import com.bikesys.bikemgmtsys.entity.User;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.UserRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 系统用户业务层
 * <p>
 * 归属「用户管理 → 系统用户」页（user/system），负责后台操作人员的
 * 增删改查、登录鉴权与密码管理。
 * <p>
 * 本类相对早期版本修复了三处缺陷：
 * 1. 密码明文存储 → BCrypt 哈希（并支持老明文密码登录时透明升级）；
 * 2. 登录接口返回实体带出密码 → 改返回不含密码的 {@link UserDTO}；
 * 3. 抛裸 RuntimeException → 抛 {@link BizException}，错误语义统一。
 */
@Service
public class UserService {

    /** 角色字典：ADMIN=管理员 STAFF=普通员工（与前端、user.sql 保持一致） */
    private static final Map<String, String> ROLE_NAMES = Map.of(
            User.ROLE_ADMIN, "管理员",
            User.ROLE_STAFF, "普通员工"
    );

    /** 状态字典：1=启用 0=禁用 */
    private static final Map<Integer, String> STATUS_NAMES = Map.of(
            User.STATUS_ENABLED, "启用",
            User.STATUS_DISABLED, "禁用"
    );

    /** 分页参数上限：防止前端传入过大 size 拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 用户名长度上限，与 user.sql 中 username VARCHAR(50) 保持一致 */
    private static final int MAX_USERNAME_LENGTH = 50;

    /** 密码长度下限：过短易被暴力破解 */
    private static final int MIN_PASSWORD_LENGTH = 6;

    /** 密码长度上限：BCrypt 只取前 72 字节，过长的输入没有意义且浪费哈希时间 */
    private static final int MAX_PASSWORD_LENGTH = 72;

    /** 姓名长度上限，与 user.sql 中 real_name VARCHAR(50) 保持一致 */
    private static final int MAX_REAL_NAME_LENGTH = 50;

    /** 电话长度上限，与 user.sql 中 phone VARCHAR(20) 保持一致 */
    private static final int MAX_PHONE_LENGTH = 20;

    /**
     * BCrypt 哈希的固定前缀特征。
     * <p>
     * 用于识别「库里的密码是哈希还是早期版本留下的明文」：
     * BCrypt 结果形如 $2a$10$...，长度恒为 60。
     */
    private static final String[] BCRYPT_PREFIXES = {"$2a$", "$2b$", "$2y$"};

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    // ==================================================================
    // 一、登录与注册（对外既有契约，保持兼容）
    // ==================================================================

    /**
     * 用户注册
     * <p>
     * 兼容早期前端的调用方式（只提交 username/password），
     * 其余字段取默认值：角色 STAFF、状态启用。
     *
     * @param user 注册信息（至少含 username 与 password）
     * @return 新建用户（不含密码的展示对象）
     */
    @Transactional
    public UserDTO register(User user) {
        validateUsername(user.getUsername());
        validatePassword(user.getPassword());

        if (userRepository.existsByUsername(user.getUsername())) {
            throw new BizException("用户名已经存在");
        }

        User entity = new User();
        entity.setUsername(user.getUsername().trim());
        // 存哈希，不存明文
        entity.setPassword(passwordEncoder.encode(user.getPassword()));
        entity.setRealName(StringUtils.hasText(user.getRealName()) ? user.getRealName().trim() : null);
        entity.setPhone(StringUtils.hasText(user.getPhone()) ? user.getPhone().trim() : null);
        // 注册接口不对外开放「建管理员」的能力，一律普通员工，需要管理员请由系统用户页调整
        entity.setRole(User.ROLE_STAFF);
        entity.setStatus(User.STATUS_ENABLED);

        return toDTO(userRepository.save(entity));
    }

    /**
     * 用户登录
     * <p>
     * 含一个兼容处理：早期版本把密码明文存库，若检测到该用户的密码不是 BCrypt
     * 格式，则用明文比对，并在比对成功后**顺手把库里的值升级为哈希**。
     * 这样老账号（admin/test 等）无需重置密码即可继续登录，
     * 且登录一次后就自动完成迁移，不会永远停留在明文状态。
     *
     * @param user 登录信息（username + password 明文）
     * @return 登录成功的用户（不含密码的展示对象）
     */
    @Transactional
    public UserDTO login(User user) {
        if (!StringUtils.hasText(user.getUsername())) {
            throw new BizException("请输入用户名");
        }
        if (!StringUtils.hasText(user.getPassword())) {
            throw new BizException("请输入密码");
        }

        User dbUser = userRepository.findByUsername(user.getUsername().trim())
                .orElseThrow(() -> new BizException("用户名不存在"));

        String rawPassword = user.getPassword();
        String stored = dbUser.getPassword();

        if (isBcryptHash(stored)) {
            if (!passwordEncoder.matches(rawPassword, stored)) {
                throw new BizException("密码错误");
            }
        } else {
            // 历史明文密码：先按明文比对
            if (!stored.equals(rawPassword)) {
                throw new BizException("密码错误");
            }
            // 比对通过后立即升级为 BCrypt，完成透明迁移
            dbUser.setPassword(passwordEncoder.encode(rawPassword));
            userRepository.save(dbUser);
        }

        // 禁用账号不允许登录（放在密码校验之后，避免「账号已禁用」提示
        // 被用来探测某个用户名是否存在）
        if (dbUser.getStatus() != null && dbUser.getStatus() == User.STATUS_DISABLED) {
            throw new BizException("该账号已被禁用，请联系管理员");
        }

        return toDTO(dbUser);
    }

    // ==================================================================
    // 二、查 —— 分页与详情
    // ==================================================================

    /**
     * 系统用户分页查询
     *
     * @param page     页码（从 1 开始）
     * @param size     每页条数
     * @param username 用户名（模糊，可空）
     * @param realName 真实姓名（模糊，可空）
     * @param role     角色（精确，可空）
     * @param status   状态（精确，可空）
     * @return 分页结果
     */
    public PageResult<UserDTO> pageUsers(int page, int size, String username,
                                        String realName, String role, Integer status) {
        Pageable pageable = buildPageable(page, size);

        Specification<User> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(username)) {
                predicates.add(cb.like(root.get("username"), "%" + username.trim() + "%"));
            }
            if (StringUtils.hasText(realName)) {
                predicates.add(cb.like(root.get("realName"), "%" + realName.trim() + "%"));
            }
            if (StringUtils.hasText(role)) {
                predicates.add(cb.equal(root.get("role"), role.trim()));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<User> result = userRepository.findAll(spec, pageable);
        return PageResult.of(result, this::toDTO);
    }

    /**
     * 用户详情
     *
     * @param id 用户 ID
     * @return 用户展示对象
     */
    public UserDTO getUser(Long id) {
        return toDTO(requireUser(id));
    }

    /**
     * 角色字典（前端下拉数据源）
     *
     * @return [{role, roleName}]
     */
    public List<Map<String, String>> listRoleOptions() {
        // Map.of 不保证遍历顺序，此处按业务重要性显式排列：管理员在前
        return List.of(
                Map.of("role", User.ROLE_ADMIN, "roleName", ROLE_NAMES.get(User.ROLE_ADMIN)),
                Map.of("role", User.ROLE_STAFF, "roleName", ROLE_NAMES.get(User.ROLE_STAFF))
        );
    }

    /**
     * 状态字典（前端下拉数据源）
     *
     * @return [{status, statusName}]
     */
    public List<Map<String, Object>> listStatusOptions() {
        return List.of(
                Map.of("status", User.STATUS_ENABLED, "statusName", STATUS_NAMES.get(User.STATUS_ENABLED)),
                Map.of("status", User.STATUS_DISABLED, "statusName", STATUS_NAMES.get(User.STATUS_DISABLED))
        );
    }

    // ==================================================================
    // 三、增 —— 新增系统用户
    // ==================================================================

    /**
     * 新增系统用户（管理员在系统用户页创建账号）
     *
     * @param user 用户信息（username/password 必填）
     * @return 新建用户展示对象
     */
    @Transactional
    public UserDTO addUser(User user) {
        validateUsername(user.getUsername());
        validatePassword(user.getPassword());

        if (userRepository.existsByUsername(user.getUsername().trim())) {
            throw new BizException("用户名已经存在");
        }

        User entity = new User();
        entity.setUsername(user.getUsername().trim());
        entity.setPassword(passwordEncoder.encode(user.getPassword()));
        entity.setRealName(normalize(user.getRealName(), MAX_REAL_NAME_LENGTH, "真实姓名"));
        entity.setPhone(normalize(user.getPhone(), MAX_PHONE_LENGTH, "联系电话"));
        entity.setRole(normalizeRole(user.getRole()));
        entity.setStatus(normalizeStatus(user.getStatus()));

        return toDTO(userRepository.save(entity));
    }

    // ==================================================================
    // 四、改 —— 编辑用户与重置密码
    // ==================================================================

    /**
     * 编辑系统用户
     * <p>
     * 不支持在此修改密码（走 {@link #resetPassword}），避免误改密码把人锁在门外。
     * <p>
     * 含「最后一个管理员」保护：不允许把最后一个启用中的管理员降级为员工。
     *
     * @param id   用户 ID
     * @param form 待更新字段
     * @return 更新后的展示对象
     */
    @Transactional
    public UserDTO updateUser(Long id, User form) {
        User dbUser = requireUser(id);

        if (StringUtils.hasText(form.getUsername())) {
            String newUsername = form.getUsername().trim();
            validateUsername(newUsername);
            if (userRepository.existsByUsernameAndIdNot(newUsername, id)) {
                throw new BizException("用户名已经存在");
            }
            dbUser.setUsername(newUsername);
        }

        if (form.getRealName() != null) {
            dbUser.setRealName(normalize(form.getRealName(), MAX_REAL_NAME_LENGTH, "真实姓名"));
        }
        if (form.getPhone() != null) {
            dbUser.setPhone(normalize(form.getPhone(), MAX_PHONE_LENGTH, "联系电话"));
        }

        if (StringUtils.hasText(form.getRole())) {
            String newRole = normalizeRole(form.getRole());
            ensureNotLastAdmin(dbUser, newRole, dbUser.getStatus(), "降级");
            dbUser.setRole(newRole);
        }

        if (form.getStatus() != null) {
            int newStatus = normalizeStatus(form.getStatus());
            ensureNotLastAdmin(dbUser, dbUser.getRole(), newStatus, "禁用");
            dbUser.setStatus(newStatus);
        }

        return toDTO(userRepository.save(dbUser));
    }

    /**
     * 重置密码
     *
     * @param id          用户 ID
     * @param rawPassword 新密码（明文，服务端立刻哈希）
     * @return 更新后的展示对象
     */
    @Transactional
    public UserDTO resetPassword(Long id, String rawPassword) {
        validatePassword(rawPassword);
        User dbUser = requireUser(id);
        dbUser.setPassword(passwordEncoder.encode(rawPassword));
        return toDTO(userRepository.save(dbUser));
    }

    /**
     * 切换启用 / 禁用状态
     *
     * @param id     用户 ID
     * @param status 目标状态（1启用 0禁用）
     * @return 更新后的展示对象
     */
    @Transactional
    public UserDTO changeStatus(Long id, Integer status) {
        User dbUser = requireUser(id);
        int newStatus = normalizeStatus(status);
        ensureNotLastAdmin(dbUser, dbUser.getRole(), newStatus, "禁用");
        dbUser.setStatus(newStatus);
        return toDTO(userRepository.save(dbUser));
    }

    // ==================================================================
    // 五、删
    // ==================================================================

    /**
     * 删除系统用户
     * <p>
     * 不允许删除最后一个启用中的管理员，否则系统将再无人能管理用户与设置。
     *
     * @param id 用户 ID
     */
    @Transactional
    public void deleteUser(Long id) {
        User dbUser = requireUser(id);
        ensureNotLastAdmin(dbUser, null, User.STATUS_DISABLED, "删除");
        userRepository.delete(dbUser);
    }

    // ==================================================================
    // 六、内部工具
    // ==================================================================

    /**
     * 取用户，不存在则 404
     *
     * @param id 用户 ID
     * @return 用户实体
     */
    private User requireUser(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("用户不存在或已被删除"));
    }

    /**
     * 「最后一个管理员」保护
     * <p>
     * 触发条件：该用户当前是**启用中的管理员**，且本次操作会让它不再是
     * 启用中的管理员（被禁用 / 被降级 / 被删除），而系统中已无其它
     * 启用中的管理员。此时拒绝操作。
     *
     * @param dbUser    当前用户
     * @param newRole   目标角色（不涉及角色变更时传当前角色；删除时传 null）
     * @param newStatus 目标状态（删除时传 0 禁用）
     * @param action    动作名称，用于拼提示语（禁用/降级/删除）
     */
    private void ensureNotLastAdmin(User dbUser, String newRole, Integer newStatus, String action) {
        boolean wasActiveAdmin = User.ROLE_ADMIN.equals(dbUser.getRole())
                && dbUser.getStatus() != null
                && dbUser.getStatus() == User.STATUS_ENABLED;
        if (!wasActiveAdmin) {
            return;
        }

        boolean staysActiveAdmin = User.ROLE_ADMIN.equals(newRole)
                && newStatus != null
                && newStatus == User.STATUS_ENABLED;
        if (staysActiveAdmin) {
            return;
        }

        long remaining = userRepository.countByRoleAndStatus(User.ROLE_ADMIN, User.STATUS_ENABLED);
        // remaining 含自身，故 <= 1 表示操作后一个都不剩
        if (remaining <= 1) {
            throw new BizException("系统必须至少保留一名启用状态的管理员，无法" + action);
        }
    }

    /**
     * 校验用户名
     *
     * @param username 用户名
     */
    private void validateUsername(String username) {
        if (!StringUtils.hasText(username)) {
            throw new BizException("请输入用户名");
        }
        if (username.trim().length() > MAX_USERNAME_LENGTH) {
            throw new BizException("用户名不能超过 " + MAX_USERNAME_LENGTH + " 个字符");
        }
    }

    /**
     * 校验密码强度与长度
     *
     * @param password 明文密码
     */
    private void validatePassword(String password) {
        if (!StringUtils.hasText(password)) {
            throw new BizException("请输入密码");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new BizException("密码长度不能少于 " + MIN_PASSWORD_LENGTH + " 位");
        }
        if (password.length() > MAX_PASSWORD_LENGTH) {
            throw new BizException("密码长度不能超过 " + MAX_PASSWORD_LENGTH + " 位");
        }
    }

    /**
     * 判断给定字符串是否为 BCrypt 哈希
     *
     * @param value 库中存的密码值
     * @return true=已是哈希
     */
    private boolean isBcryptHash(String value) {
        if (value == null) {
            return false;
        }
        for (String prefix : BCRYPT_PREFIXES) {
            if (value.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 角色归一化：空值取默认员工，非法值拒绝
     *
     * @param role 角色码
     * @return 合法角色码
     */
    private String normalizeRole(String role) {
        if (!StringUtils.hasText(role)) {
            return User.ROLE_STAFF;
        }
        String value = role.trim().toUpperCase();
        if (!ROLE_NAMES.containsKey(value)) {
            throw new BizException("角色只能是 ADMIN 或 STAFF");
        }
        return value;
    }

    /**
     * 状态归一化：空值取默认启用，非法值拒绝
     *
     * @param status 状态码
     * @return 合法状态码
     */
    private int normalizeStatus(Integer status) {
        if (status == null) {
            return User.STATUS_ENABLED;
        }
        if (status != User.STATUS_ENABLED && status != User.STATUS_DISABLED) {
            throw new BizException("状态只能是 1（启用）或 0（禁用）");
        }
        return status;
    }

    /**
     * 可空文本字段归一化：空串转 null（避免库里存空字符串），并校验长度
     *
     * @param value     原值
     * @param maxLength 最大长度
     * @param fieldName 字段中文名（用于提示）
     * @return 归一化后的值
     */
    private String normalize(String value, int maxLength, String fieldName) {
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
     * @return 分页参数（按 id 倒序，新账号在前）
     */
    private Pageable buildPageable(int page, int size) {
        int safePage = Math.max(page, 1) - 1;
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "id"));
    }

    /**
     * 实体 → 展示对象（补角色名与状态名）
     *
     * @param user 用户实体
     * @return 展示对象
     */
    private UserDTO toDTO(User user) {
        String roleName = ROLE_NAMES.getOrDefault(user.getRole(), user.getRole());
        String statusName = STATUS_NAMES.getOrDefault(user.getStatus(), "未知");
        return UserDTO.of(user, roleName, statusName);
    }
}
