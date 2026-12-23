plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

repositories {
    mavenCentral()
}

val embeddedPostgresVersion = property("embeddedPostgresVersion") as String
val postgresBinariesVersion = property("postgresBinariesVersion") as String

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("io.zonky.test:embedded-postgres:$embeddedPostgresVersion")
    testImplementation(enforcedPlatform("io.zonky.test.postgres:embedded-postgres-binaries-bom:$postgresBinariesVersion"))
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-darwin-arm64v8")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-linux-arm64v8")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // These tests run the two real boot jars as separate processes against one database.
    val batch5Jar = project(":batch5-job").layout.buildDirectory.file("libs/batch5-job.jar")
    val batch6Jar = project(":batch6-job").layout.buildDirectory.file("libs/batch6-job.jar")
    val wrongStarterJar = project(":batch6-wrong-starter").layout.buildDirectory.file("libs/batch6-wrong-starter.jar")
    dependsOn(":batch5-job:bootJar", ":batch6-job:bootJar", ":batch6-wrong-starter:bootJar")
    inputs.files(batch5Jar, batch6Jar, wrongStarterJar)
    systemProperty("batch6.wrong-starter.jar", wrongStarterJar.get().asFile.absolutePath)
    systemProperty("batch5.jar", batch5Jar.get().asFile.absolutePath)
    systemProperty("batch6.jar", batch6Jar.get().asFile.absolutePath)
    val evidence = layout.buildDirectory.file("evidence.txt")
    outputs.file(evidence)
    doFirst { evidence.get().asFile.delete() }
    systemProperty("evidence.file", evidence.get().asFile.absolutePath)
}
