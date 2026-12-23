// The batch6-job sources with the starter name that Boot 3 used. It builds and runs, but stores no metadata.
plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

repositories {
    mavenCentral()
}

sourceSets.main {
    java.srcDir("../batch6-job/src/main/java")
    resources.srcDir("../batch6-job/src/main/resources")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-batch")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    runtimeOnly("org.postgresql:postgresql")
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-parameters")
}
