package com.xiaoyan;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 算一卦后端服务启动类。
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.xiaoyan")
public class XiaoyanApplication {

    public static void main(String[] args) {
        SpringApplication.run(XiaoyanApplication.class, args);
    }
}
