package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.JacksonIOException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;

/** Jackson 3 exceptions are unchecked and no longer extend IOException. */
class ExceptionsTest {

    static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** Still compiles, because Files.readString throws IOException. The bad JSON now gets past the catch. */
    static String loadWithOldCatch(Path file) {
        try {
            String json = Files.readString(file);
            return MAPPER.readValue(json, OrderLine.class).toString();
        }
        catch (IOException ex) {
            return "fallback";
        }
    }

    static String loadWithNewCatch(Path file) {
        try {
            String json = Files.readString(file);
            return MAPPER.readValue(json, OrderLine.class).toString();
        }
        catch (IOException | JacksonException ex) {
            return "fallback";
        }
    }

    @RestController
    static class OldHandler {
        @GetMapping("/import")
        OrderLine read() {
            return MAPPER.readValue("{\"sku\":", OrderLine.class);
        }

        @ExceptionHandler(IOException.class)
        ResponseEntity<String> badJson() {
            return ResponseEntity.unprocessableContent().body("bad json");
        }
    }

    @RestController
    static class NewHandler {
        @GetMapping("/import")
        OrderLine read() {
            return MAPPER.readValue("{\"sku\":", OrderLine.class);
        }

        @ExceptionHandler(JacksonException.class)
        ResponseEntity<String> badJson() {
            return ResponseEntity.unprocessableContent().body("bad json");
        }
    }

    @Test
    void catchIOExceptionSilentlyStopsCatchingBadJson(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("settings.json"), "{\"sku\":");

        Throwable escaped = catchThrowable(() -> loadWithOldCatch(file));
        Captured.save("exceptions-escaped", escaped.toString());
        assertThat(escaped).isInstanceOf(StreamReadException.class).isInstanceOf(RuntimeException.class)
                .isNotInstanceOf(IOException.class);

        assertThat(loadWithNewCatch(file)).isEqualTo("fallback");
    }

    @Test
    void exceptionHandlerForIOExceptionStopsMatching() throws Exception {
        try (RunningApp app = RunningApp.start(OldHandler.class)) {
            assertThat(app.get("/import").statusCode()).isEqualTo(500);
        }
        try (RunningApp app = RunningApp.start(NewHandler.class)) {
            assertThat(app.get("/import").statusCode()).isEqualTo(422);
        }
    }

    @Test
    void realIoFailuresArriveWrapped() {
        InputStream broken = new ByteArrayInputStream(new byte[0]) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return sneak(new IOException("connection reset"));
            }
        };
        Throwable failure = catchThrowable(() -> MAPPER.readValue(broken, OrderLine.class));
        Captured.save("exceptions-io", Captured.causes(failure));
        assertThat(failure).isInstanceOf(JacksonIOException.class).hasCauseInstanceOf(IOException.class);
    }

    @Test
    void hierarchy() {
        assertThat(JacksonException.class.getSuperclass()).isEqualTo(RuntimeException.class);
        assertThat(JacksonException.class).isAssignableFrom(DatabindException.class);
        assertThat(JacksonException.class).isAssignableFrom(StreamReadException.class);
        assertThat(JacksonException.class).isAssignableFrom(JacksonIOException.class);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> int sneak(Throwable ex) throws T {
        throw (T) ex;
    }
}
