package app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The real file system. Names are converted to and from paths through file URIs, which keep the
 * raw bytes of a name whatever the locale's encoding is.
 */
final class DiskStore implements Store {
    private final Path dir;
    private final Path archiveDir;

    DiskStore(Path dir) {
        this.dir = dir;
        this.archiveDir = dir.resolve("archive");
    }

    @Override
    public Optional<String> readConfig() throws IOException {
        try {
            byte[] bytes = Files.readAllBytes(dir.resolve("retention.conf"));
            return Optional.of(new String(bytes, StandardCharsets.ISO_8859_1));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }

    @Override
    public List<String> listFiles() throws IOException {
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    names.add(nameOf(entry));
                }
            }
        }
        return names;
    }

    @Override
    public void delete(String name) throws IOException {
        Files.delete(child(dir, name));
    }

    @Override
    public boolean isArchived(String name) {
        return Files.exists(child(archiveDir, name), LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public void archive(String name, String archivedName) throws IOException {
        if (!Files.isDirectory(archiveDir)) {
            Files.createDirectory(archiveDir);
        }
        Files.move(child(dir, name), child(archiveDir, archivedName));
    }

    @Override
    public void appendLog(String line) throws IOException {
        Files.write(dir.resolve("sweep.log"), line.getBytes(StandardCharsets.ISO_8859_1),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static String nameOf(Path path) {
        String uri = path.toUri().getRawPath();
        String encoded = uri.substring(uri.lastIndexOf('/') + 1);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < encoded.length(); i++) {
            if (encoded.charAt(i) == '%') {
                bytes.write(Integer.parseInt(encoded, i + 1, i + 3, 16));
                i += 2;
            } else {
                bytes.write(encoded.charAt(i));
            }
        }
        return bytes.toString(StandardCharsets.ISO_8859_1);
    }

    private static Path child(Path parent, String name) {
        // The URI of an existing directory ends in "/"; the archive directory may not exist yet.
        String base = parent.toUri().toString();
        StringBuilder uri = new StringBuilder(base);
        if (!base.endsWith("/")) {
            uri.append('/');
        }
        for (char b : name.toCharArray()) {
            uri.append('%').append(Character.forDigit(b >> 4, 16)).append(Character.forDigit(b & 15, 16));
        }
        return Path.of(URI.create(uri.toString()));
    }
}
