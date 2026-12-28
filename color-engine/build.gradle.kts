import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit5.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

tasks.register<JavaExec>("renderBenchmarks") {
    group = "verification"
    description = "Runs DaylightEngine over test-photos/ and generates after/, sheets/, contact_sheet.jpg, metrics.json, and report.json"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.daylight.colorengine.benchmark.BenchmarkRunner")
    val iterName = (project.findProperty("iter") as String?) ?: "iter1"
    args(
        rootProject.file("test-photos").absolutePath,
        rootProject.file("iterations/$iterName").absolutePath,
        iterName,
    )
    jvmArgs("-Djava.awt.headless=true", "-Xmx1024m")
}
