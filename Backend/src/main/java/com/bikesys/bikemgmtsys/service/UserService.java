package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.entity.User;
import com.bikesys.bikemgmtsys.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * 用户注册
     */
    public User register(User user) {

        // 1. 判断用户名是否已经存在
        if (userRepository.existsByUsername(user.getUsername())) {
            throw new RuntimeException("用户名已经存在");
        }

        // 2. 保存用户
        return userRepository.save(user);
    }
    /**
     * 用户注册
     */
    public User login(User user) {
        // 1. 按用户名查用户
        Optional<User> dbUser = userRepository.findByUsername(user.getUsername());

        // 2. 用户不存在
        if (dbUser.isEmpty()) {
            throw new RuntimeException("用户名不存在");
        }

        // 3. 比对密码
        if (!dbUser.get().getPassword().equals(user.getPassword())) {
            throw new RuntimeException("密码错误");
        }

        // 4. 登录成功,返回用户信息(不含密码更规范)
        return dbUser.get();
    }
}