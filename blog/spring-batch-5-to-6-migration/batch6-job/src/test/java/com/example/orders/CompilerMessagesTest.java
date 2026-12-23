package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.step.builder.ChunkOrientedStepBuilder;

/** Runs javac on Batch 5 code with the Batch 6 jars, and keeps the exact messages. */
class CompilerMessagesTest {

    @TempDir
    Path classes;

    @Test
    void theDeprecatedChunkMethod() {
        String messages = compile("""
                import org.springframework.batch.core.repository.JobRepository;
                import org.springframework.batch.core.step.Step;
                import org.springframework.batch.core.step.builder.StepBuilder;
                import org.springframework.transaction.PlatformTransactionManager;
                class Snippet {
                    Step step(JobRepository jobRepository, PlatformTransactionManager transactionManager) {
                        return new StepBuilder("step", jobRepository)
                            .<String, String>chunk(10, transactionManager)
                            .reader(() -> null)
                            .writer(chunk -> { })
                            .build();
                    }
                }
                """);
        Evidence.record("javac on chunk(10, transactionManager)", messages);
        assertThat(messages).contains("[removal] <I,O>chunk(int,PlatformTransactionManager) in StepBuilder has been "
                + "deprecated and marked for removal");
    }

    @Test
    void jobLauncherAndFriends() {
        String messages = compile("""
                import org.springframework.batch.core.launch.JobLauncher;
                import org.springframework.batch.core.repository.explore.JobExplorer;
                import org.springframework.batch.test.JobLauncherTestUtils;
                class Snippet {
                    JobLauncher launcher;
                    JobExplorer explorer;
                    JobLauncherTestUtils utils;
                }
                """);
        Evidence.record("javac on JobLauncher, JobExplorer, JobLauncherTestUtils", messages);
        assertThat(messages).doesNotContain("error:").contains("[removal] JobLauncher in org.springframework.batch.core.launch");
    }

    @Test
    void enableBatchProcessingWithADataSource() {
        String messages = compile("""
                import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing;
                @EnableBatchProcessing(dataSourceRef = "batchDataSource")
                class Snippet { }
                """);
        Evidence.record("javac on @EnableBatchProcessing(dataSourceRef = ...)", messages);
        assertThat(messages).contains("cannot find symbol");
    }

    @Test
    void aTaskExecutorThatIsNotAsync() {
        String messages = compile("""
                import org.springframework.batch.core.repository.JobRepository;
                import org.springframework.batch.core.step.builder.StepBuilder;
                import org.springframework.core.task.TaskExecutor;
                class Snippet {
                    void step(JobRepository jobRepository, TaskExecutor taskExecutor) {
                        new StepBuilder("step", jobRepository).<String, String>chunk(10).taskExecutor(taskExecutor);
                    }
                }
                """);
        Evidence.record("javac on taskExecutor(TaskExecutor)", messages);
        assertThat(messages).contains("AsyncTaskExecutor");
    }

    @Test
    void builderVariableInBatch61() {
        String messages = compile("""
                import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
                class Snippet {
                    FlatFileItemReaderBuilder<String> builder = new FlatFileItemReaderBuilder<String>().targetType(String.class);
                }
                """);
        Evidence.record("javac on FlatFileItemReaderBuilder<T> b = ....targetType(...) with 6.1", messages);
        assertThat(messages).contains("incompatible types");
    }

    @Test
    void asyncItemProcessorPackages() {
        String messages = compile("""
                class Snippet {
                    org.springframework.batch.integration.async.AsyncItemProcessor<String, String> old;
                    org.springframework.batch.core.step.item.AsyncItemProcessor<String, String> current;
                }
                """);
        Evidence.record("javac on AsyncItemProcessor in both packages", messages);
        assertThat(messages).doesNotContain("error:").contains("AsyncItemProcessor");
    }

    @Test
    void theWholeBatch5JobAgainstBatch6() throws Exception {
        List<JavaFileObject> sources;
        try (Stream<Path> files = Files.walk(Path.of("../batch5-job/src/main/java"))) {
            sources = files.filter(file -> file.toString().endsWith(".java")).map(this::source).toList();
        }
        String messages = compile(sources);
        List<String> summary = messages.lines().filter(line -> line.matches("\\d+ (errors|warnings)")).toList();
        List<String> missingPackages = messages.lines()
            .filter(line -> line.contains("does not exist"))
            .map(line -> line.substring(line.indexOf("package")))
            .distinct()
            .toList();
        Evidence.record("javac on the unchanged Batch 5 job", summary + " " + missingPackages);
        assertThat(missingPackages).contains("package org.springframework.batch.item does not exist");
    }

    /** scripts/rewrite-imports.sh is enough to compile the Batch 5 job. What remains is the deprecation. */
    @Test
    void theBatch5JobAfterTheImportScript(@TempDir Path rewritten) throws Exception {
        Path original = Path.of("../batch5-job/src/main/java/com/example/orders");
        try (Stream<Path> files = Files.list(original)) {
            for (Path file : files.toList()) {
                Files.copy(file, rewritten.resolve(file.getFileName()));
            }
        }
        Process script = new ProcessBuilder("../scripts/rewrite-imports.sh", rewritten.toString()).inheritIO().start();
        assertThat(script.waitFor()).isZero();
        List<JavaFileObject> sources;
        try (Stream<Path> files = Files.list(rewritten)) {
            sources = files.map(this::source).toList();
        }
        String messages = compile(sources);
        List<String> found = messages.lines()
            .filter(line -> line.contains("error:") || line.contains("warning:"))
            .map(line -> line.substring(line.lastIndexOf('/') + 1))
            .toList();
        Evidence.record("javac on the Batch 5 job after rewrite-imports.sh", found);
        assertThat(found).hasSize(1).allMatch(line -> line.contains("warning: [removal]"));
    }

    @Test
    @SuppressWarnings("removal")
    void builderMethodsThatTheNewStepDoesNotHave() {
        Set<String> missing = publicMethods(org.springframework.batch.core.step.builder.FaultTolerantStepBuilder.class);
        missing.removeAll(publicMethods(ChunkOrientedStepBuilder.class));
        Evidence.record("On FaultTolerantStepBuilder but not on ChunkOrientedStepBuilder", missing);
        assertThat(missing).contains("noRollback", "noSkip", "noRetry", "backOffPolicy");
    }

    private static Set<String> publicMethods(Class<?> type) {
        Set<String> names = new TreeSet<>();
        for (Method method : type.getMethods()) {
            if (method.getDeclaringClass() != Object.class && !method.isBridge()) {
                names.add(method.getName());
            }
        }
        return names;
    }

    private String compile(String code) {
        JavaFileObject source = new SimpleJavaFileObject(URI.create("string:///Snippet.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
        return "\n" + compile(List.of(source)).indent(2).stripTrailing();
    }

    /** Returns what javac prints. */
    private String compile(List<JavaFileObject> sources) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        StringWriter output = new StringWriter();
        compiler.getTask(output, null, null, List.of("-Xlint:removal", "-Xlint:deprecation", "-Xmaxerrs", "1000", "-proc:none",
                "-classpath", System.getProperty("java.class.path"), "-d", this.classes.toString()), null, sources).call();
        return output.toString();
    }

    private JavaFileObject source(Path file) {
        return new SimpleJavaFileObject(file.toUri(), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) throws java.io.IOException {
                return Files.readString(file);
            }
        };
    }
}
