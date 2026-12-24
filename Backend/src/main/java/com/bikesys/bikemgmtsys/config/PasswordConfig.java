package com.bikesys.bikemgmtsys.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 密码编码器配置
 * <p>
 * 单独声明 {@link PasswordEncoder} Bean 而不是在 Service 里直接 new，
 * 原因有二：
 * 1. 便于日后整体替换算法（如换 Argon2）时只改这一处；
 * 2. 单元测试可注入一个「不加密」的实现，避免测试里到处是哈希值。
 * <p>
 * 为什么选 BCrypt：
 * - 自带随机盐，同一密码每次哈希结果都不同，彩虹表失效；
 * - 计算强度可调（strength），可随硬件提升加大成本；
 * - 是不可逆哈希，即便数据库泄露也无法直接还原出明文密码。
 * <p>
 * 注意：BCrypt 哈希固定 60 字符，数据库 password 列为 VARCHAR(255)，容量充足。
 */
@Configuration
public class PasswordConfig {

    /**
     * 密码编码器
     * <p>
     * strength 取 10（2^10 次迭代）——Spring Security 默认值，
     * 单次校验约几十毫秒：对登录接口可接受，同时足以抵御暴力破解。
     *
     * @return BCrypt 密码编码器
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }
}
