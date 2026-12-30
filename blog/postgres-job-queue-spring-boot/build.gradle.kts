plugins {
    java
    id("org.springframework.boot") version "4.2.1"
}

group = "com.example"
version = "0.0.1-SNAPSHOT"
description = "Postgres as a job queue in Spring Boot, benchmarked against pgmq, db-scheduler and Kafka"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("com.github.kagkarlsson:db-scheduler-spring-boot-4-starter:17.3.0")
    implementation("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging {
        showStandardStreams = true
        events("passed", "failed", "skipped")
    }
    // The tests talk to the containers in compose.yaml, so a cached result means nothing.
    outputs.upToDateWhen { false }
}
