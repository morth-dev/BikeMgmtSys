package com.bikesys.bikemgmtsys.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局异常处理器
 * <p>
 * 取代各 Controller 里逐个 try/catch：Service 抛出的异常在这里统一转成
 * 固定结构 {code, message} 返回前端，前端只需读 data.message 即可提示用户。
 * <p>
 * 映射规则：
 * BizException        → 使用其自带 code（400 参数/规则不通过，404 数据不存在）
 * 并发冲突类异常      → 409，提示「数据已被他人修改，请刷新后重试」
 * 其它 RuntimeException → 400（如 UserService 抛出的“用户名已经存在”“密码错误”）
 * 兜底 Exception      → 500，且不把内部堆栈细节暴露给前端
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 业务异常：Service 层主动抛出的可预期错误
     *
     * @param e 业务异常
     * @return {code, message} + 对应 HTTP 状态码
     */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<Map<String, Object>> handleBizException(BizException e) {
        log.warn("业务异常: {}", e.getMessage());
        return build(e.getCode(), e.getMessage());
    }

    /**
     * 并发冲突：乐观锁 / 悲观锁 / 死锁
     * <p>
     * {@link ConcurrencyFailureException} 是 Spring 对「并发冲突」的统一父类，
     * 覆盖了本项目会用到的全部情形：
     * <ul>
     *   <li>乐观锁冲突（车辆/维修单带 {@code @Version}）—— 两个请求同时想占用同一辆车</li>
     *   <li>悲观锁等待（租借记录结算时用的 {@code PESSIMISTIC_WRITE}）—— 重复点击归还</li>
     *   <li>数据库死锁或锁等待超时</li>
     * </ul>
     * <b>为什么必须单独处理</b>：这类异常的 message 是一整段 Hibernate 内部描述
     * （形如 “Row was updated or deleted by another transaction... batch update returned 0”），
     * 直接透传给前台用户毫无意义、且看起来像个程序崩溃。
     * 转成「刷新后重试」才能真正指导用户下一步怎么做。
     * <p>
     * 返回 409（Conflict）而非 400：语义上不是「你填的参数不对」，
     * 而是「你操作的对象刚被别人改过」，前端可据此决定是否自动刷新列表。
     *
     * @param e 并发冲突异常
     * @return {code:409, message:友好提示}
     */
    @ExceptionHandler(ConcurrencyFailureException.class)
    public ResponseEntity<Map<String, Object>> handleConcurrencyFailure(ConcurrencyFailureException e) {
        log.warn("并发冲突（已被其它请求修改）: {}", e.getMessage());
        return build(409, "该数据刚被其它操作修改，请刷新后重试");
    }

    /**
     * 其它运行时异常
     * 兼容既有 Service（UserService / BikeService 的入库校验）直接抛 RuntimeException 的写法，
     * 统一按 400 处理，避免前端拿到 500 后无法展示提示。
     *
     * @param e 运行时异常
     * @return {code:400, message:异常信息}
     */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> handleRuntimeException(RuntimeException e) {
        log.warn("运行时异常: {}", e.getMessage());
        String message = (e.getMessage() == null || e.getMessage().isBlank())
                ? "操作失败，请稍后重试"
                : e.getMessage();
        return build(400, message);
    }

    /**
     * 兜底异常处理
     * 打印完整堆栈便于排查，但只向前端返回通用提示，避免泄露内部实现细节。
     *
     * @param e 未预期异常
     * @return {code:500, message:通用提示}
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleException(Exception e) {
        log.error("系统异常", e);
        return build(500, "系统繁忙，请稍后重试");
    }

    /**
     * 组装统一的 {code, message} 响应体
     *
     * @param code    业务码（与 HTTP 状态码一致）
     * @param message 提示信息
     * @return HTTP 响应
     */
    private ResponseEntity<Map<String, Object>> build(int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return ResponseEntity.status(HttpStatus.valueOf(code)).body(body);
    }
}
