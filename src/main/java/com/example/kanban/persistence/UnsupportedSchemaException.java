package com.example.kanban.persistence;

/** サポート外の {@code schemaVersion} のファイルを読もうとした（6.3）。 */
public class UnsupportedSchemaException extends PersistenceException {

    private static final long serialVersionUID = 1L;

    public UnsupportedSchemaException(int found, int supported) {
        super("unsupported schemaVersion " + found + " (supported: " + supported + ")");
    }
}
