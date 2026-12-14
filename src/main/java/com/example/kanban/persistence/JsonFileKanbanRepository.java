package com.example.kanban.persistence;

import com.example.kanban.config.KanbanProperties;
import com.example.kanban.domain.Board;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * JSON ファイルへボード集計まるごと保存するリポジトリ（詳細設計 6.1 / 6.2）。
 *
 * <p>Jackson の入出力は DTO（{@link BoardFile}）のみが行い、domain にはアノテーションを付けない（6.3）。
 */
@Component
public class JsonFileKanbanRepository implements KanbanRepository {

    private static final Logger log = LoggerFactory.getLogger(JsonFileKanbanRepository.class);

    private final JsonMapper jsonMapper;
    private final FileStore fileStore;
    private final BoardMapper mapper;
    private final BoardMigrations migrations;
    private final KanbanProperties properties;

    public JsonFileKanbanRepository(JsonMapper jsonMapper,
                                    FileStore fileStore,
                                    BoardMapper mapper,
                                    BoardMigrations migrations,
                                    KanbanProperties properties) {
        this.jsonMapper = jsonMapper;
        this.fileStore = fileStore;
        this.mapper = mapper;
        this.migrations = migrations;
        this.properties = properties;
    }

    @Override
    public Board load() throws IOException {
        Path file = properties.dataFile();
        if (!Files.exists(file)) {
            log.info("no data file at {}; starting with an empty board", file.toAbsolutePath());
            return Board.empty(properties.boardName(), Instant.now());
        }
        String json = fileStore.read(file);
        BoardFile boardFile;
        try {
            JsonNode root = jsonMapper.readTree(json);
            if (!(root instanceof ObjectNode object)) {
                throw new PersistenceException("data file must contain a JSON object: " + file.toAbsolutePath());
            }
            migrations.migrate(object, properties.schemaVersion());
            boardFile = jsonMapper.convertValue(object, BoardFile.class);
        } catch (JacksonException ex) {
            throw new PersistenceException("failed to parse " + file.toAbsolutePath() + ": " + ex.getMessage(), ex);
        }
        if (boardFile == null) {
            throw new PersistenceException("data file is empty: " + file.toAbsolutePath());
        }
        return mapper.toDomain(boardFile.toDto());
    }

    @Override
    public void save(Board board) throws IOException {
        BoardFile file = BoardFile.from(mapper.toDto(board), properties.schemaVersion());
        String json;
        try {
            json = jsonMapper.writeValueAsString(file);
        } catch (JacksonException ex) {
            throw new PersistenceException("failed to render board json: " + ex.getOriginalMessage(), ex);
        }
        fileStore.write(properties.dataFile(), json);
    }
}
