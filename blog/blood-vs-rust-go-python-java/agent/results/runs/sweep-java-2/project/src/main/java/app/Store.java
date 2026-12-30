package app;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * The file operations the retention logic needs, all relative to the swept directory.
 * File names and contents are byte strings: each char holds one byte (ISO-8859-1).
 */
interface Store {
    /** Contents of retention.conf, or empty if it does not exist. */
    Optional<String> readConfig() throws IOException;

    /** Names of the regular files directly inside the directory, in any order. */
    List<String> listFiles() throws IOException;

    void delete(String name) throws IOException;

    /** Whether anything at all is called {@code name} in the archive directory. */
    boolean isArchived(String name) throws IOException;

    /** Moves a file into the archive directory, creating it if needed. Never overwrites. */
    void archive(String name, String archivedName) throws IOException;

    void appendLog(String line) throws IOException;
}
