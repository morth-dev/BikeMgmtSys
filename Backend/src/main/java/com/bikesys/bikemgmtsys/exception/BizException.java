package com.bikesys.bikemgmtsys.exception;

import lombok.Getter;

/**
 * 业务异常
 * <p>
 * Service 层校验不通过（参数非法、编号重复、状态流转不合法、数据不存在等）时抛出，
 * 由 {@link GlobalExceptionHandler} 统一转换为 {code, message} 响应。
 * <p>
 * 携带 code 的目的：让“资源不存在(404)”与“参数/规则不通过(400)”在 HTTP 层可区分，
 * 前端据此决定是提示用户改输入还是刷新列表。
 */
@Getter
public class BizException extends RuntimeException {

    /** 400 = 参数/业务规则不通过；404 = 目标数据不存在 */
    private final int code;

    /**
     * 以 400（参数或业务规则不通过）构造异常
     *
     * @param message 面向用户的提示语
     */
    public BizException(String message) {
        this(400, message);
    }

    /**
     * 指定状态码构造异常
     *
     * @param code    HTTP 状态码
     * @param message 面向用户的提示语
     */
    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * 数据不存在（404）的快捷构造
     *
     * @param message 面向用户的提示语
     * @return 404 业务异常
     */
    public static BizException notFound(String message) {
        return new BizException(404, message);
    }
}
