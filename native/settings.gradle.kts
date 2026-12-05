pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        // GCS mirror: avoids repo.maven.apache.org HTTP 429 on sharded CI runners; Maven Central stays the fallback.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Lets a host that lacks JDK 17 (build) or JDK 21 (Robolectric/host-test launcher) download it
    // (ADR §8, audit #10).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Dev loop (tool/dev/README.md): `oc.buildRoot` in local.properties moves every project's build/ directory under that
// folder, for a worktree whose own drive is short of space. Unset (CI, the VPS, other worktrees): nothing changes.
java.util.Properties()
    .apply { settingsDir.resolve("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
    .getProperty("oc.buildRoot")
    ?.takeIf { it.isNotBlank() }
    ?.let { root ->
        gradle.beforeProject {
            layout.buildDirectory.set(File(root, if (path == ":") "root" else path.drop(1).replace(':', '/')))
        }
    }

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        // GCS mirror: avoids repo.maven.apache.org HTTP 429 on sharded CI runners; Maven Central stays the fallback.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral()
        // P12-FIX-LINUX-VOICE (plan 03 §0 settings, plan 10 §2.2): vendored, hash-pinned artifacts.
        // Only the sherpa-onnx
        // group resolves here; tools/vendor/fetch.sh fills it and third_party/SHA256SUMS pins it.
        // Termux v0.118.3 from JitPack; third_party/SHA256SUMS pins the emulator AAR, checked when the
        // TermuxSessionFork transform (build-logic) strips the upstream TerminalSession classes.
        exclusiveContent {
            forRepository { maven { url = uri("https://jitpack.io") } }
            filter { includeGroup("com.github.termux.termux-app") }
        }
        exclusiveContent {
            forRepository {
                maven {
                    url = settingsDir.resolve("third_party/maven").toURI()
                    metadataSources {
                        mavenPom()
                        artifact()
                    }
                }
            }
            filter { includeGroup("com.k2fsa.sherpa.onnx") }
        }
    }
}

if (
    !settingsDir
        .resolve(
            "third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-android/2.0.1/sherpa-onnx-android-2.0.1.aar"
        )
        .isFile
) {
    logger.warn(
        "sherpa-onnx 2.0.1 is missing: run native/tools/vendor/fetch.sh (the app build needs it for offline voice)."
    )
}

// Shared remote build cache (tools/FACTORY.md). Opt-in by environment: a machine without OC_BUILD_CACHE_URL (CI, a fresh
// clone) builds exactly as before. Every machine reads; the factory machines (VPS, PC, desktop) also push.
// OC_BUILD_CACHE_PUSH=false makes a machine read-only. The credentials come from the environment, never from the repo.
System.getenv("OC_BUILD_CACHE_URL")
    ?.takeIf { it.isNotBlank() }
    ?.let { cacheUrl ->
        buildCache {
            remote<HttpBuildCache> {
                setUrl(cacheUrl)
                isAllowInsecureProtocol = cacheUrl.startsWith("http://")
                isPush = System.getenv("OC_BUILD_CACHE_PUSH") != "false"
                val user = System.getenv("OC_BUILD_CACHE_USER")
                val password = System.getenv("OC_BUILD_CACHE_PASSWORD")
                if (!user.isNullOrBlank() && !password.isNullOrBlank()) {
                    credentials {
                        username = user
                        this.password = password
                    }
                }
            }
        }
    }

rootProject.name = "opencode-mobile-native"

// Module discovery (plan 03 S2): every direct child folder of these layer folders that holds a
// build.gradle.kts is a
// module. Adding a module never edits this file. MODULE_OWNERS is the gate (ModuleOwnersTest in
// :quality).
val layerFolders = listOf("core", "protocol", "engine", "ui", "feature", "android", "tools")

for (layer in layerFolders) {
    val dir = settingsDir.resolve(layer)
    if (!dir.isDirectory) continue
    dir.listFiles()!!
        .filter { it.isDirectory && it.resolve("build.gradle.kts").isFile }
        .sortedBy { it.name }
        .forEach { include(":$layer:${it.name}") }
}

listOf("androidApp", "desktopApp", "quality", "benchmark")
    .filter { settingsDir.resolve("$it/build.gradle.kts").isFile }
    .forEach { include(":$it") }
include(":spike:acp-sdk")

// Vendored forks of published libraries (third_party/<name>/README.md: what changed and why, the upstream licence). Each
// takes the place of the artifact it forks wherever that artifact resolves, so the modules allowed to declare it
// (ExternalRules) keep declaring it and get the fork; no module depends on the folder directly.
include(":third_party:backdrop")
gradle.beforeProject {
    configurations.configureEach {
        resolutionStrategy.dependencySubstitution {
            substitute(module("io.github.kyant0:backdrop"))
                .using(project(":third_party:backdrop"))
                .because("Kyant0 backdrop 2.0.1 with the half-resolution liquid layer (third_party/backdrop/README.md)")
        }
    }
}
