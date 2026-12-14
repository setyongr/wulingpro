plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.10" apply false
}

tasks.register<Delete>("clean") {
    delete(layout.buildDirectory, layout.projectDirectory.dir("vendor-sdk/build"))
}
