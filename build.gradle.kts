plugins {
    kotlin("multiplatform") version "2.1.20"
}

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(21)
    jvm()
    js {
        browser {
            webpackTask { enabled = false }
            runTask { enabled = false }
            testTask { enabled = false }
        }
        useEsModules()
        binaries.executable()
    }
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

/** The playable site: index.html plus the compiled ES modules, ready for any static host. */
val site by tasks.registering(Sync::class) {
    dependsOn("jsProductionExecutableCompileSync", "jsProcessResources")
    from(layout.buildDirectory.dir("compileSync/js/main/productionExecutable/kotlin")) { exclude("*.map") }
    from(layout.buildDirectory.dir("processedResources/js/main"))
    into(layout.buildDirectory.dir("site"))
}
