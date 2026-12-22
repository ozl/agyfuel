// widget-core/build.gradle.kts
plugins {
    kotlin("multiplatform") version "1.9.0"
    `maven-publish`
}

kotlin {
    jvm()
    iosX64()
    iosArm64()
    sourceSets {
        val commonMain by getting {
            dependencies {
                // Antigravity client uses websockets (ktor)
                implementation("io.ktor:ktor-client-core:2.3.0")
                implementation("io.ktor:ktor-client-websockets:2.3.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.5.0")
            }
        }
    }
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["kotlin"])
        }
    }
}
