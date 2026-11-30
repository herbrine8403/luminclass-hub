import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.2.20"
    kotlin("plugin.serialization") version "2.2.20"
    application
}

group = "com.luminclass"
version = "0.1.0"

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation("io.ktor:ktor-server-core-jvm:3.6.2")
    implementation("io.ktor:ktor-server-netty-jvm:3.6.2")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:3.6.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.6.2")
    implementation("ch.qos.logback:logback-classic:1.5.38")
}

application {
    mainClass.set("com.luminclass.hub.ApplicationKt")
}
