package com.sujian.common.result;

import lombok.Data;

/**
 * 统一响应封装（也叫 "Result 工具类" 或 "API 响应模板"）
 *
 * <p><b>为什么需要它？</b></p>
 * <pre>
 * 前端调用接口时，返回的数据格式必须固定。比如：
 *   成功：{ "code": 200, "message": "success", "data": { ... } }
 *   失败：{ "code": 400, "message": "用户名已存在", "data": null }
 *
 * 如果没有统一封装，有的 Controller 直接 return User，有的 return Map，
 * 前端就要适配多种格式，容易出 bug。
 * </pre>
 *
 * <p><b>设计思路：</b></p>
 * <ul>
 *   <li>泛型 {@code <T>}：data 字段可以是任意类型（User、List<User>、Page<User> 等）</li>
 *   <li>静态工厂方法 ok() / fail()：调用方不用 new，直接 R.ok(data) 即可</li>
 *   <li>code=200 表示成功，非 200 表示业务错误（HTTP 状态码始终是 200）</li>
 * </ul>
 *
 * <p><b>为什么不直接用 HTTP 状态码区分？</b></p>
 * 因为HTTP 400/500 在前端容易被拦截或自动重试，而用 code 字段可以让前端
 * 统一处理逻辑，更灵活。
 *
 * @param <T> 业务数据类型
 */
@Data  // Lombok 自动生成 getter/setter/toString/equals/hashCode，不用手写
public class R<T> {

    /** 响应码：200 成功，其他为业务错误码 */
    private Integer code;

    /** 提示信息：成功时通常为 "success"，失败时为错误原因 */
    private String message;

    /** 业务数据：可以是任意类型，由泛型 T 决定 */
    private T data;

    // ==================== 构造方法 ====================

    /** 空参构造：Lombok 反序列化或框架反射时需要 */
    public R() {}

    /** 全参构造：供静态工厂方法内部使用 */
    public R(Integer code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    // ==================== 静态工厂方法 ====================
    // 为什么要用静态工厂方法？
    // 原因1：调用简洁，R.ok(user) 比 new R(200, "success", user) 易读得多
    // 原因2：可以扩展（比如将来加一个 R.okWithMsg() 方法）而不改调用方代码

    /**
     * 成功响应（带数据）
     * @param data 业务数据，可为 null
     */
    public static <T> R<T> ok(T data) {
        return new R<>(200, "success", data);
    }

    /**
     * 成功响应（无数据）
     * 比如注册成功、删除成功，不需要返回具体数据
     */
    public static <T> R<T> ok() {
        return ok(null);
    }

    /**
     * 失败响应（只有一个 message，code 默认 400）
     * 最常用的失败方法，90% 的场景用它
     */
    public static <T> R<T> fail(String message) {
        return new R<>(400, message, null);
    }

    /**
     * 失败响应（自定义 code 和 message）
     * 比如需要区分"参数错误 400"和"权限不足 403"时用这个
     */
    public static <T> R<T> fail(Integer code, String message) {
        return new R<>(code, message, null);
    }
}
