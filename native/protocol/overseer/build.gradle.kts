plugins { id("oc.kmp.library") }

// :protocol:overseer — the Overseer API v1 client: the `overseer://pair` link, the bearer-token reads (goals, work
// board, state) and the two writes (decision, answer). Foundation slice: in memory only, nothing persisted or shown.
kotlin {
    sourceSets.commonMain.dependencies {
        api(project(":core:common"))
        api(project(":core:model"))
        api(project(":core:net"))
        implementation(project(":core:security"))
        // Lists whose item shape the server has not frozen yet are handed on as JSON (OverseerClient.kt).
        api(libs.kotlinx.serialization.json)
    }
    sourceSets.commonTest.dependencies {
        implementation("io.ktor:ktor-client-mock:${libs.versions.ktor.get()}")
    }
}
