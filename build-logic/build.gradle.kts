plugins {
    `kotlin-dsl`
}

group = "dev.wuling.buildlogic"
version = "0.1.0"

repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    // The convention plugin applies and programs against the pinned AGP.
    implementation("com.android.tools.build:gradle:8.13.2")
}
