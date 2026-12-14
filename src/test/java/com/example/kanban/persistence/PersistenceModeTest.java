package com.example.kanban.persistence;

import com.example.kanban.persistence.jpa.JpaKanbanRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import javax.sql.DataSource;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 既定（{@code kanban.persistence=json}）では DB 自動設定が完全に無効であることを確かめる（設計 11 / NF1）。
 *
 * <p>{@code spring-boot-starter-data-jpa} と H2 がクラスパスに載ったままでも、
 * データソース・EntityManagerFactory・テーブルが作られないことを検証する。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "kanban.data-file=target/mode-json-absent.json",
        "server.port=0"
})
class JsonModeKeepsDatabaseDisabledTest {

    @Autowired
    KanbanRepository repository;

    @Autowired
    ApplicationContext context;

    @Test
    @DisplayName("既定は JSON 実装。DataSource / EntityManagerFactory は生成されない")
    void jsonModeHasNoDatabaseBeans() {
        assertThat(repository).isInstanceOf(JsonFileKanbanRepository.class);

        Map<String, DataSource> dataSources = context.getBeansOfType(DataSource.class);
        assertThat(dataSources).isEmpty();
        assertThat(context.containsBean("entityManagerFactory")).isFalse();
        assertThat(context.containsBean("transactionManager")).isFalse();
        assertThat(context.getBeanNamesForType(JpaKanbanRepository.class)).isEmpty();
    }

    @Test
    @DisplayName("kanban.persistence の既定値は JSON")
    void persistenceDefaultsToJson() {
        assertThat(context.getEnvironment().getProperty("kanban.persistence")).isEqualTo("json");
    }
}
