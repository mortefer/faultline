// Protocol core: plain Kotlin/JVM, no Android dependency, shared by :cli and (later) :app.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}
