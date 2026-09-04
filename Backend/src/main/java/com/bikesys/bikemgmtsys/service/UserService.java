package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.entity.User;
import com.bikesys.bikemgmtsys.repository.UserRepository;
import org.springframework.stereotype.Service;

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
}