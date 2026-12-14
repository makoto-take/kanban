package com.example.kanban.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 詳細設計 6.2 / NF3: {@link FileStore} のアトミック書き込み。 */
class FileStoreTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("NF3: temp + ATOMIC_MOVE で書き、後片付けをする（.bak も残さない）")
    void writesAtomically() throws IOException {
        Path target = directory.resolve("nested").resolve("board.json");
        FileStore store = new FileStore();

        store.write(target, "{\"schemaVersion\":1}");
        store.write(target, "{\"schemaVersion\":2}");

        assertThat(Files.readString(target)).isEqualTo("{\"schemaVersion\":2}");
        try (Stream<Path> files = Files.walk(directory)) {
            List<String> names = files.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .toList();
            assertThat(names).containsExactly("board.json");
        }
    }

    @Test
    @DisplayName("6.2-4: 書き込み失敗は再試行後に IOException。一時ファイルは残さない")
    void removesTempOnFailure() throws IOException {
        Path blocker = directory.resolve("blocker");
        Files.writeString(blocker, "i am a file");
        Path target = blocker.resolve("board.json"); // 存在しない親ディレクトリ作成に失敗する
        FileStore store = new FileStore();

        assertThatThrownBy(() -> store.write(target, "{\"schemaVersion\":1}"))
                .isInstanceOf(IOException.class);

        try (Stream<Path> files = Files.list(directory)) {
            assertThat(files.map(path -> path.getFileName().toString()).toList())
                    .containsExactly("blocker");
        }
    }

    @Test
    @DisplayName("6.2: 読み取りは UTF-8（日本語タイトルを壊さない）")
    void readsUtf8() throws IOException {
        Path target = directory.resolve("board.json");
        FileStore store = new FileStore();

        store.write(target, "{\"title\":\"未着手\"}");

        assertThat(store.read(target)).contains("未着手");
    }
}
