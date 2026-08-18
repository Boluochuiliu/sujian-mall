package com.sujian.common.exception;

import lombok.Getter;

/**
 * 业务异常类
 *
 * <p><b>为什么要有这个类？</b></p>
 * <pre>
 * 项目中会遇到两类异常：
 *   1. 程序错误：空指针、数组越界、数据库连接失败 → 应该记录日志并返回 500
 *   2. 业务错误：用户名重复、库存不足、密码错误 → 应该返回明确的错误提示
 *
 * BizException 就是专门用来标记"业务错误"的。
 * 它继承 RuntimeException，所以不需要 try-catch 声明，可以直接 throw。
 * </pre>
 *
 * <p><b>和普通 Exception 的区别？</b></p>
 * <ul>
 *   <li>普通 Exception：程序出 bug 了，比如 NullPointerException</li>
 *   <li>BizException：逻辑上不正确，但代码没 bug，比如"用户已存在"</li>
 * </ul>
 *
 * <p><b>为什么用 @Getter 而不是 @Data？</b></p>
 * 异常类只需要 getter，不需要 setter（异常一旦抛出，code 和 message 不应该被修改）。
 * 用 @Getter 更语义清晰，也防止误调用 setter 修改异常信息。
 *
 * @see GlobalExceptionHandler 全局异常处理器，捕获此类并转换为 R 响应
 */
@Getter  // 只生成 getter，不生成 setter，符合异常的不可变性
public class BizException extends RuntimeException {

    /**
     * 错误码
     * 200 成功，400 参数错误，401 未认证，403 无权限，500 系统错误
     */
    private final Integer code;

    /**
     * 全参构造
     * @param code    错误码
     * @param message 错误提示信息
     */
    public BizException(Integer code, String message) {
        super(message);  // 调用父类构造函数，存储异常消息（用于日志和堆栈跟踪）
        this.code = code;
    }

    /**
     * 单参构造：简化写法，code 默认为 400
     * 大部分业务错误用这个就够了，不用每次都写 code
     */
    public BizException(String message) {
        this(400, message);
    }
}
