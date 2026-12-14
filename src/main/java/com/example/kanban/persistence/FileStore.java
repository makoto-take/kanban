package com.example.kanban.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * アトミックなファイル読み書き（詳細設計 6.2 / NF3）。
 *
 * <p>{@code <file>.tmp.<nano>} へ書いてから {@code ATOMIC_MOVE} で差し替える。
 * 対応しないファイルシステムでは {@code .bak} へ退避してから置換する。
 * {@link IOException} は最大 {@value #MAX_ATTEMPTS} 回まで再試行する。
 */
@Component
public class FileStore {

    private static final Logger log = LoggerFactory.getLogger(FileStore.class);

    static final int MAX_ATTEMPTS = 3;

    /** UTF-8 でテキストを読み出す。 */
    public String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /** 再試行つきで書き込む。全て失敗すると最後の {@link IOException} を送出する。 */
    public void write(Path target, String content) throws IOException {
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                writeOnce(target, content);
                return;
            } catch (IOException ex) {
                lastFailure = ex;
                log.warn("failed to write {} (attempt {}/{})", target, attempt, MAX_ATTEMPTS, ex);
                sleepBackoff(attempt);
            }
        }
        throw lastFailure;
    }

    private void writeOnce(Path target, String content) throws IOException {
        Path absolute = target.toAbsolutePath();
        Path directory = absolute.getParent();
        if (directory != null) {
            Files.createDirectories(directory);
        }
        Path temp = absolute.resolveSibling(absolute.getFileName() + ".tmp." + System.nanoTime());
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Path backup = absolute.resolveSibling(absolute.getFileName() + ".bak");
                if (Files.exists(absolute)) {
                    Files.move(absolute, backup, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            // 正常時は移动済みで存在しない。失敗時の残骸だけを消す（M2 テスト: tmp 残存なし）。
            Files.deleteIfExists(temp);
        }
    }

    private void sleepBackoff(int attempt) {
        if (attempt >= MAX_ATTEMPTS) {
            return;
        }
        try {
            Thread.sleep(20L * attempt);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
