plugins {
    java
    id("org.springframework.boot") version "4.2.1"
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
    // Boot 4 split the starter. Plain spring-boot-starter-batch no longer stores metadata in a database.
    implementation("org.springframework.boot:spring-boot-starter-batch-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.batch:spring-batch-test")
    // A real PostgreSQL server, started from its own binaries. No Docker needed.
    testImplementation("io.zonky.test:embedded-postgres:$embeddedPostgresVersion")
    testImplementation(enforcedPlatform("io.zonky.test.postgres:embedded-postgres-binaries-bom:$postgresBinariesVersion"))
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-darwin-arm64v8")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-linux-arm64v8")
    testImplementation("tools.jackson.core:jackson-databind") // Jackson 3
    testImplementation("com.fasterxml.jackson.core:jackson-databind") // Jackson 2, for the deprecated serializer
    testImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    testImplementation("org.springframework.batch:spring-batch-integration") // the old AsyncItemProcessor package
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:removal", "-parameters"))
}

tasks.test {
    useJUnitPlatform()
    // CompilerMessagesTest compiles the Batch 5 job against the Batch 6 jars.
    inputs.dir("../batch5-job/src/main/java")
    inputs.file("../scripts/rewrite-imports.sh")
    // Every test appends what it measured here. scripts/show-evidence.sh prints both side by side.
    val evidence = layout.buildDirectory.file("evidence.txt")
    outputs.file(evidence)
    doFirst { evidence.get().asFile.delete() }
    systemProperty("evidence.file", evidence.get().asFile.absolutePath)
}
