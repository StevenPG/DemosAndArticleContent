package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every compile error in the article, from the real javac, and the fixed version of the same file. */
class CompileErrorsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            OldImport                | package com.fasterxml.jackson.databind does not exist
            AnnotationsRenamedToo    | package tools.jackson.annotation does not exist
            MutatingMapper           | symbol:   method registerModule(SimpleModule)
            OldExceptions            | symbol:   class JsonProcessingException
            CatchIOException         | exception IOException is never thrown in body of corresponding try statement
            OldDeserializer          | symbol:   class JsonDeserializer
            HalfMigratedDeserializer | overridden method does not throw IOException
            OldSerializer            | symbol:   class JsonSerializer
            HalfMigratedSerializer   | symbol:   method writeStringField(String,String)
            OldJavaTimeModule        | package com.fasterxml.jackson.datatype.jsr310 does not exist
            OldDateFeature           | symbol:   variable WRITE_DATES_AS_TIMESTAMPS
            OldBootCustomizer        | package org.springframework.boot.autoconfigure.jackson does not exist
            OldBootAutoConfiguration | symbol:   class JsonComponent
            OldBuilder               | class file for com.fasterxml.jackson.databind.ObjectMapper not found
            """)
    void brokenSnippetFails(String name, String expected) throws Exception {
        Javac.Result result = Javac.broken(name + ".java");
        Captured.save("javac-" + name, result.output());
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.output()).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = { "OldImport", "AnnotationsRenamedToo", "MutatingMapper", "OldExceptions", "CatchIOException",
            "OldDeserializer", "OldSerializer", "OldJavaTimeModule", "OldDateFeature", "OldBootCustomizer",
            "OldBootAutoConfiguration", "OldBuilder" })
    void fixedSnippetCompiles(String name) throws Exception {
        Javac.Result result = Javac.fixed(name + ".java", "-Xlint:all", "-Werror");
        assertThat(result.output()).isEmpty();
        assertThat(result.exitCode()).isZero();
    }
}
