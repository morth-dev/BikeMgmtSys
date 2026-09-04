package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.entity.User;
import com.bikesys.bikemgmtsys.service.UserService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/user")
// 解决前端跨域问题
@CrossOrigin(origins = "http://localhost:5173")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    /**
     * 用户注册
     *
     * POST /api/user/register
     */
    @PostMapping("/register")
    public User register(@RequestBody User user) {

        return userService.register(user);
    }


    @PostMapping("/login")
    public User login(@RequestBody User user) {

        return userService.login(user);
    }
}