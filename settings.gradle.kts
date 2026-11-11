rootProject.name = "tachyonscript"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/") {
            name = "papermc"
            content {
                includeGroup("io.papermc.paper")
                includeGroup("com.mojang")
                includeGroup("net.md-5")
            }
        }
        // Optional plugin APIs (compileOnly, non-transitive; see docs/dependencies.md).
        maven("https://repo.nexomc.com/releases") {
            name = "nexo"
            content { includeGroup("com.nexomc") }
        }
        maven("https://repo.oraxen.com/releases") {
            name = "oraxen"
            content { includeGroup("io.th0rgal") }
        }
        maven("https://repo.codemc.io/repository/maven-releases/") {
            name = "codemc"
            content { includeGroup("com.github.retrooper") }
        }
        maven("https://mvn.lumine.io/repository/maven-public/") {
            name = "lumine"
            content { includeGroup("io.lumine") }
        }
    }
}

include(
    "tachyon-api",
    "tachyon-language",
    "tachyon-ir",
    "tachyon-compiler",
    "tachyon-security",
    "tachyon-runtime",
    "tachyon-engine",
    "tachyon-stdlib",
    "tachyon-platform-paper",
    "tachyon-plugin",
    "tachyon-cli",
    "tachyon-tests",
    "tachyon-benchmarks",
    "tachyon-integration",
)
