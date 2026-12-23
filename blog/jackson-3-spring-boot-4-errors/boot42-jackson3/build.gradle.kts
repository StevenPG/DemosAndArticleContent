// AFTER: Spring Boot 4.2 with only Jackson 3. This is what a plain upgrade gives you.
dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.1"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
