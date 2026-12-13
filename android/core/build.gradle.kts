// Plain Kotlin (no Android): protocol, tilt math and the TV-side game server.
// Shared by :phone and :tv, and testable on the JVM in CI.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Runs the TV server without a screen, for the fake-phone smoke test in CI.
tasks.register<JavaExec>("headlessTv") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.couchbox.core.HeadlessTvKt")
}
