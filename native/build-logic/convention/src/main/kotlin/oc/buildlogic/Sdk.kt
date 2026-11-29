package oc.buildlogic

import com.android.build.api.dsl.CompileSdkSpec
import org.gradle.api.Project
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType

/** SDK levels (ADR §8). Audit BLOCKER 2: Compose 1.13 requires compileSdk 37 minor level 1, so it is not optional. */
internal object Sdk {
    const val COMPILE = 37
    const val COMPILE_MINOR = 1 // platforms;android-37.1 must be installed (sdkmanager "platforms;android-37.1")
    const val TARGET = 36 // targetSdk 37 is its own slice after the switch (ADR §8)
    const val MIN = 26

    /** The one way every convention sets compileSdk (application, library and AGP-KMP DSL share CompileSdkSpec). */
    fun CompileSdkSpec.ocCompileSdk() {
        version = release(COMPILE) { minorApiLevel = COMPILE_MINOR }
    }
}

/** JDK levels (ADR §8): bytecode and module toolchains on 17; Android host tests and Robolectric launch on 21 (audit #10). */
internal object Jdk {
    const val BUILD = 17
    const val TEST_LAUNCHER = 21
}

/**
 * B-CI-343 (B-CI-342 did it for :android:media alone): Robolectric fetched its android-all jars from Maven Central as
 * a test class started, and a failed fetch on a CI runner failed unrelated classes (`classMethod`, at
 * MavenArtifactFetcher.java:130). Gradle now resolves every jar the tests use into one fixed folder (cached, retried),
 * and every Robolectric test task runs offline against that folder.
 */
internal object RobolectricJars {
    private const val TASK = "robolectricJars"
    private const val FOLDER = "robolectric-jars"
    private const val INSTRUMENTATION = "i7"

    /**
     * API level → `android-all-instrumented` build of Robolectric 4.17, for every SDK a test runs on. 23 is the
     * default of a library test that names no SDK (AndroidCameraHardwareTest). A missing level fails its test with
     * "Path is not a file: …/robolectric-jars/<the jar>", which names the build to add here.
     */
    private val BUILDS =
        mapOf(
            "23" to "6.0.1_r3-robolectric-r1",
            "26" to "8.0.0_r4-robolectric-r1",
            "30" to "11-robolectric-6757853",
            "32" to "12.1-robolectric-8229987",
            "35" to "15-robolectric-13954326",
            "36" to "16-robolectric-13921718",
            "37" to "17-robolectric-15733970",
        )

    /** The test tasks [isRobolectric] picks read the jars only from the fixed folder, which Gradle fills first. */
    fun Project.ocRobolectricOffline(isRobolectric: (Test) -> Boolean) {
        val jars = jarsTask()
        val folder = rootProject.layout.buildDirectory.dir(FOLDER).get().asFile.absolutePath
        tasks.withType<Test>().matching { isRobolectric(it) }.configureEach {
            dependsOn(jars)
            systemProperty("robolectric.offline", "true")
            systemProperty("robolectric.dependency.dir", folder)
        }
    }

    /**
     * One task in the root project fills the folder for every module, so each jar is copied once. One configuration
     * per level: in a single one, Gradle's conflict resolution would keep only the highest android-all version.
     */
    private fun Project.jarsTask(): TaskProvider<Sync> =
        with(rootProject) {
            if (TASK in tasks.names) {
                tasks.named<Sync>(TASK)
            } else {
                val sdks =
                    BUILDS.map { (level, build) ->
                        val jar = "org.robolectric:android-all-instrumented:$build-$INSTRUMENTATION"
                        configurations.create("robolectricSdk$level") { isTransitive = false }.also {
                            dependencies.add(it.name, jar)
                        }
                    }
                tasks.register<Sync>(TASK) {
                    from(sdks)
                    into(layout.buildDirectory.dir(FOLDER))
                }
            }
        }
}
