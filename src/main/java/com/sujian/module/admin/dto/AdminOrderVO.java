package com.sujian.module.admin.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单分页查询响应 VO（管理后台用，含用户信息）
 */
@Data
public class AdminOrderVO {
    private Long id;
    private String orderNo;
    private Long userId;
    private String userName;
    private String userPhone;
    private BigDecimal totalAmount;
    private BigDecimal discountAmount;
    private BigDecimal couponAmount;
    private Integer pointsDeduct;
    private BigDecimal pointsCost;
    private BigDecimal payAmount;
    private Integer status;
    private LocalDateTime expireTime;
    private LocalDateTime paidAt;
    private LocalDateTime createdAt;
    private List<AdminOrderItemVO> items;

    @Data
    public static class AdminOrderItemVO {
        private Long id;
        private Long skuId;
        private String name;
        private String image;
        private String spec;
        private BigDecimal price;
        private Integer quantity;
        private BigDecimal subtotal;
    }
}
