package com.sujian;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@MapperScan("com.sujian.module.*.mapper")
@EnableScheduling // 开启定时任务（P4 优惠券预热用）
public class SujianApplication {
    public static void main(String[] args) {
        SpringApplication.run(SujianApplication.class, args);
    }
}
