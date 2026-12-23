// Spring Boot 4.2 with Jackson 2 back on the classpath, through the deprecated
// compatibility module.
dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.1"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-jackson2")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.springframework.boot:spring-boot-properties-migrator")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
