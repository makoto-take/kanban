package com.example.kanban.domain.exception;

/** {@code expectedVersion} と現在版数の不一致（HTTP 409 / code {@code VERSION_CONFLICT}、F9）。 */
public class OptimisticConflictException extends DomainException {

    private static final long serialVersionUID = 1L;

    private final long expectedVersion;
    private final long currentVersion;

    public OptimisticConflictException(long expectedVersion, long currentVersion) {
        super("expectedVersion " + expectedVersion + " but current version is " + currentVersion);
        this.expectedVersion = expectedVersion;
        this.currentVersion = currentVersion;
    }

    public long expectedVersion() {
        return expectedVersion;
    }

    public long currentVersion() {
        return currentVersion;
    }
}
