plugins {
    `java-library`
    `maven-publish`
}

dependencies {
    val bom = platform(libs.spring.boot.dependencies)

    api(project(":rate-limiter-core"))

    // Spring is "provided" by the application that uses the starter, so it is compile-only here.
    compileOnly(bom)
    compileOnly("org.springframework.boot:spring-boot-starter-webmvc")

    // Generates META-INF/spring-configuration-metadata.json for IDE auto-completion of ratelimit.*
    annotationProcessor(bom)
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    testImplementation(testFixtures(project(":rate-limiter-core")))
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}

java {
    withSourcesJar()
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            artifactId = "rate-limiter-spring-boot-starter"
            from(components["java"])
        }
    }
}
