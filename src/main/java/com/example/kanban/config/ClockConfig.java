package com.example.kanban.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 共通 Bean（詳細設計 3.4 の拡張点）。
 */
@Configuration
public class ClockConfig {

    /** タイムスタンプ生成用の時計。テストでは {@code Clock.fixed(...)} 等へ差し替えられる。 */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}