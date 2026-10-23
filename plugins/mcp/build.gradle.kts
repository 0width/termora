plugins {
    alias(libs.plugins.kotlin.jvm)
}


project.version = "0.0.1"


dependencies {
    testImplementation(kotlin("test"))
    // 主工程类（如 Application.getVersion）在 initialize 响应中被引用，单测运行期需要可见
    testImplementation(project(":"))
    compileOnly(project(":"))
}

apply(from = "$rootDir/plugins/common.gradle.kts")
