plugins {
    kotlin("multiplatform") version "2.4.21"
}

// 安卓与苹果共用的纯逻辑。安卓侧吃 jvm() 打出的 jar（build-manual.sh 把它一起编进 dex），
// 苹果侧吃 iOS 目标。commonMain 里不许出现 java.* 与 android.*。
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8) }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// App 编译与打包要用的全部 jar：shared 本体＋运行时依赖（kotlin-stdlib 等）
val appLibs by tasks.registering(Sync::class) {
    from(tasks.named("jvmJar"))
    from(configurations.named("jvmRuntimeClasspath"))
    into(layout.buildDirectory.dir("app-libs"))
}
