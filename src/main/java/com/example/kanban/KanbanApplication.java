package com.example.kanban;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * カンバンボードアプリの起動クラス（詳細設計 M0）。
 *
 * <p>{@code mvn spring-boot:run} だけで起動する（NF1）。ポートは {@code KANBAN_PORT}、
 * データファイルは {@code KANBAN_DATA} で上書きできる。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class KanbanApplication {

    public static void main(String[] args) {
        SpringApplication.run(KanbanApplication.class, args);
    }
}
