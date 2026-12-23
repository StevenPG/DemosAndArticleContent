/*
 * Three modules, one shared application.
 *
 * Every module compiles the same sources from shared/ against a different
 * Spring Boot version or a different set of Jackson jars. If a test passes in
 * boot35-baseline and the same behaviour is gone in boot42-jackson3, the
 * dependencies are the only thing that changed.
 *
 * There is no Spring Boot Gradle plugin here because one build cannot load two
 * versions of it. The Boot BOM does the version management instead.
 */
subprojects {
    apply(plugin = "java")

    repositories { mavenCentral() }

    extensions.configure<JavaPluginExtension> {
        toolchain { languageVersion = JavaLanguageVersion.of(21) }
    }

    extensions.configure<SourceSetContainer> {
        named("main") { java.srcDir(rootProject.file("shared/src/main/java")) }
        named("test") { java.srcDir(rootProject.file("shared/src/test/java")) }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.add("-parameters")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // Test classes are independent and every app uses a random port.
        maxParallelForks = 3
        // Real messages land here, and the article quotes these files.
        systemProperty("captured.dir", rootProject.file("captured/${project.name}").path)
        systemProperty("snippets.dir", rootProject.file("snippets").path)
        // Keep machine-specific settings out of the captured output.
        systemProperty("user.timezone", "America/New_York")
        systemProperty("user.language", "en")
        inputs.dir(rootProject.file("snippets"))
        outputs.dir(rootProject.file("captured/${project.name}"))
        testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
}
