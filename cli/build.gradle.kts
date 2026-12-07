// Command-line tool for the Mac: talks to the real VNCI through :core.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
}

application {
    mainClass.set("com.mortefer.faultline.cli.MainKt")
    applicationName = "faultline"
}
