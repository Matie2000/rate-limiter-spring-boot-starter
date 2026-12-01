plugins {
    `java-library`
    `java-test-fixtures` // shares the FakeTicker test helper with the other modules' tests
    `maven-publish`
}

// No production dependencies on purpose: the core must stay usable without Spring.

java {
    withSourcesJar()
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            artifactId = "rate-limiter-core"
            from(components["java"])
        }
    }
}
