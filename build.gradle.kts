plugins {
    // Declared here only so that every module uses the same plugin version.
    alias(libs.plugins.spring.boot) apply false
}

// Configuration shared by all modules. Module-specific dependencies live in each module's own file.
subprojects {
    apply(plugin = "java-library")

    group = "dev.yefymovych"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(21)
        }
    }

    tasks.withType<JavaCompile> {
        options.compilerArgs.add("-parameters")
    }

    // The Spring Boot BOM supplies versions for the test libraries in every module.
    // For the core module this affects tests only: its production code has no Spring dependency.
    dependencies {
        "testImplementation"(platform(rootProject.libs.spring.boot.dependencies))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testImplementation"("org.assertj:assertj-core")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test> {
        useJUnitPlatform()
    }
}
