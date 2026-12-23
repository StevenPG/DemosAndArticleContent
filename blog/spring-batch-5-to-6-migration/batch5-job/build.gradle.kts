plugins {
    java
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

java {
    toolchain {
        // Batch 6 keeps Java 17 as its baseline, so both modules compile and test on 17.
        languageVersion = JavaLanguageVersion.of(17)
    }
}

repositories {
    mavenCentral()
}

val embeddedPostgresVersion = property("embeddedPostgresVersion") as String
val postgresBinariesVersion = property("postgresBinariesVersion") as String

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-batch")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.batch:spring-batch-test")
    // A real PostgreSQL server, started from its own binaries. No Docker needed.
    testImplementation("io.zonky.test:embedded-postgres:$embeddedPostgresVersion")
    testImplementation(enforcedPlatform("io.zonky.test.postgres:embedded-postgres-binaries-bom:$postgresBinariesVersion"))
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-darwin-arm64v8")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-linux-arm64v8")
    testImplementation("com.fasterxml.jackson.core:jackson-databind")
    testImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:removal", "-parameters"))
}

tasks.test {
    useJUnitPlatform()
    // Every test appends what it measured here. scripts/show-evidence.sh prints both side by side.
    val evidence = layout.buildDirectory.file("evidence.txt")
    outputs.file(evidence)
    doFirst { evidence.get().asFile.delete() }
    systemProperty("evidence.file", evidence.get().asFile.absolutePath)
}
