import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.2.20"
    kotlin("plugin.serialization") version "2.2.20"
    application
}

group = "com.luminclass"
version = "0.3.0"

repositories {
    // 这台机器上 repo1.maven.org 不通，走阿里云聚合仓；保留 central 作为兜底
    maven("https://maven.aliyun.com/repository/public")
    mavenCentral()
}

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
    // SQLite：自带 linux-aarch64 native，PRoot 里可用；FTS5 + trigram 从 3.34 起就有
    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
    implementation("ch.qos.logback:logback-classic:1.5.38")
}

application {
    mainClass.set("com.luminclass.hub.ApplicationKt")
}

// 发布用的可执行 jar：把运行期依赖一并打进去，用户 `java -jar` 即可启动
tasks.jar {
    manifest {
        attributes["Main-Class"] = "com.luminclass.hub.ApplicationKt"
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}
