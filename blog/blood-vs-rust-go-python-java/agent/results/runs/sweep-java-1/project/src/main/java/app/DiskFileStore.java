package app;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/** A real directory. */
final class DiskFileStore implements FileStore {
    private final Path dir;
    private final Path archive;

    DiskFileStore(Path dir) {
        this.dir = dir;
        this.archive = dir.resolve("archive");
    }

    @Override
    public List<String> regularFiles() throws IOException {
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                BasicFileAttributes attributes = Files.readAttributes(
                        entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isRegularFile()) {
                    names.add(nameOf(entry));
                }
            }
        }
        return names;
    }

    @Override
    public void checkArchive() throws IOException {
        try {
            if (!Files.readAttributes(archive, BasicFileAttributes.class).isDirectory()) {
                throw new NotDirectoryException(archive.toString());
            }
        } catch (NoSuchFileException absent) {
            // A dangling symlink also reads as absent, but blocks creating the directory.
            if (Files.isSymbolicLink(archive)) {
                throw new NotDirectoryException(archive.toString());
            }
        }
    }

    @Override
    public boolean existsInArchive(String name) throws IOException {
        try {
            Files.readAttributes(
                    child(archive, name), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return true;
        } catch (NoSuchFileException absent) {
            return false;
        }
    }

    @Override
    public void moveToArchive(String name, String archivedName) throws IOException {
        try {
            Files.createDirectory(archive);
        } catch (FileAlreadyExistsException present) {
            checkArchive();
        }
        // Without REPLACE_EXISTING, move refuses to overwrite.
        Files.move(child(dir, name), child(archive, archivedName));
    }

    @Override
    public void delete(String name) throws IOException {
        Files.delete(child(dir, name));
    }

    @Override
    public void appendLog(String line) throws IOException {
        Files.write(dir.resolve("sweep.log"), line.getBytes(ISO_8859_1),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    // Java decodes file names using the locale, which loses bytes (e.g. non-ASCII names under the
    // C locale). File URIs carry the raw bytes, so names are converted through them.

    private static String nameOf(Path path) {
        String raw = path.toUri().getRawPath();
        if (raw.endsWith("/")) {
            raw = raw.substring(0, raw.length() - 1);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = raw.lastIndexOf('/') + 1; i < raw.length(); i++) {
            if (raw.charAt(i) == '%') {
                bytes.write(Integer.parseInt(raw.substring(i + 1, i + 3), 16));
                i += 2;
            } else {
                bytes.write(raw.charAt(i));
            }
        }
        return bytes.toString(ISO_8859_1);
    }

    private static Path child(Path parent, String name) {
        String base = parent.toUri().getRawPath();
        if (!base.endsWith("/")) {
            base += "/";
        }
        return Path.of(URI.create("file://" + base + encode(name)));
    }

    /** Percent-encodes every byte of a byte string except '/'. */
    static String encode(String bytes) {
        StringBuilder encoded = new StringBuilder();
        for (char c : bytes.toCharArray()) {
            if (c == '/') {
                encoded.append(c);
            } else {
                encoded.append(String.format("%%%02X", (int) c));
            }
        }
        return encoded.toString();
    }
}
