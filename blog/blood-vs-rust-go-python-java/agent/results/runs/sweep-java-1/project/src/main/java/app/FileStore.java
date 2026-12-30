package app;

import java.io.IOException;
import java.util.List;

/**
 * The directory being swept, as seen by the retention logic.
 *
 * <p>File names are "byte strings": each char holds one byte of the name (ISO-8859-1). This keeps
 * names intact whatever the locale, and makes {@link String#compareTo} order them by bytes.
 */
interface FileStore {
    /** Names of the regular files directly inside the directory, in any order. */
    List<String> regularFiles() throws IOException;

    /** Fails if something that is not a directory occupies the archive directory's name. */
    void checkArchive() throws IOException;

    /** Whether any entry, of any type, has this name in the archive directory. */
    boolean existsInArchive(String name) throws IOException;

    /** Moves a file into the archive directory, creating it if needed. Never overwrites. */
    void moveToArchive(String name, String archivedName) throws IOException;

    void delete(String name) throws IOException;

    void appendLog(String line) throws IOException;
}
