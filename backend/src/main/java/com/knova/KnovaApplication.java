package com.knova;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Knova 后端入口：模块化单体（auth/knowledge/document/chat/agent/model/statistics 分包），
 * 前后端分离，只提供 REST + SSE。@EnableAsync 供文档处理流水线异步执行。
 */
@SpringBootApplication
@EnableAsync
@MapperScan("com.knova")
public class KnovaApplication {
    public static void main(String[] args) {
        SpringApplication.run(KnovaApplication.class, args);
    }
}
