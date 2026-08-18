package com.sujian.module.seckill.dto;

import lombok.Data;

/**
 * 秒杀抢购响应 VO
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本 VO 对应用户抢购接口 POST /api/seckill/grab?activityId={id} 的返回结构。
 *
 * 抢购接口返回三种结果：
 *   1. 抢购成功 → { success: true,  message: null }
 *   2. 已参与过 → { success: false, message: "您已经参与过本次秒杀" }
 *   3. 库存不足 → { success: false, message: "库存不足" }
 *   4. 系统繁忙（限流）→ { success: false, message: "系统繁忙，请稍后再试" }
 *
 * 为什么不用 R&lt;SeckillGrabVO&gt; 包裹？
 *   - 整个接口统一使用 R&lt;SeckillGrabVO&gt; 封装，
 *     外层 code=200 表示请求成功处理，inner data.success 表示业务结果。
 *   - 这样前端只需判断 data.success 即可，不用解析多个 HTTP 状态码。
 * </pre>
 *
 * <p><b>⚠️ 前端契约（必须严格遵循）：</b></p>
 * <pre>
 * 以下字段名大小写必须与前端 TypeScript 类型定义完全一致：
 *   success（boolean）, message（String）
 *
 * 缺少任何一个字段都会导致前端 TS 编译错误或运行时 undefined。
 * </pre>
 */
@Data
public class SeckillGrabVO {

    /**
     * 抢购业务结果
     *
     * <p><b>💡 为什么用 boolean 而不是 int/String？</b></p>
     * <pre>
     * boolean 语义最清晰：true=成功，false=失败。
     *
     * 前端使用方式：
     *   if (data.success) {
     *     router.push('/order/detail?orderId=' + ...)
     *   } else {
     *     ElMessage.warning(data.message)
     *   }
     *
     * 注意：即使业务失败（如已参与过），HTTP 状态码仍是 200，
     * 因为请求本身被正常处理了，只是业务上不允许继续。
     * </pre>
     */
    private Boolean success;

    /**
     * 业务提示信息
     *
     * <p><b>💡 用途说明：</b></p>
     * <pre>
     * - 成功时可以为 null 或空字符串（前端不展示）
     * - 失败时必须包含错误原因，方便前端展示给用户：
     *     "您已经参与过本次秒杀"
     *     "库存不足，请稍后再试"
     *     "系统繁忙，请稍后再试"
     *
     * ⚠️ 不要直接抛出异常让 GlobalExceptionHandler 处理，
     *   而是返回 success=false + message，让前端友好提示。
     *   这样限流、已参与等"预期内"的错误不会污染错误日志。
     * </pre>
     */
    private String message;

    // ==================== 静态工厂方法 ====================

    /**
     * 创建抢购成功的响应
     */
    public static SeckillGrabVO success() {
        SeckillGrabVO vo = new SeckillGrabVO();
        vo.setSuccess(true);
        vo.setMessage(null);
        return vo;
    }

    /**
     * 创建抢购失败的响应
     * @param message 失败原因
     */
    public static SeckillGrabVO fail(String message) {
        SeckillGrabVO vo = new SeckillGrabVO();
        vo.setSuccess(false);
        vo.setMessage(message);
        return vo;
    }
}
