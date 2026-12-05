import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult

plugins { id("oc.kmp.library") }

kotlin {
    sourceSets.commonMain.dependencies {
        implementation("com.agentclientprotocol:acp-model:0.35.0")
        implementation("com.agentclientprotocol:acp-ktor-client:0.35.0")
    }
}

abstract class AcpComponentArguments : CommandLineArgumentProvider {
    @get:Input
    abstract val coordinates: ListProperty<String>

    override fun asArguments() = listOf("-Dacp.spike.components=${coordinates.get().joinToString(",")}")
}

val desktopRuntime = configurations.getByName("desktopTestRuntimeClasspath")
val acpComponents = desktopRuntime.incoming.resolutionResult.rootComponent.map { root ->
    root.dependencies.filterIsInstance<ResolvedDependencyResult>()
        .mapNotNull { it.selected.id as? ModuleComponentIdentifier }
        .filter { it.group == "com.agentclientprotocol" }
        .map { "${it.module}:${it.version}" }
        .sorted()
}

tasks.named<Test>("desktopTest") {
    jvmArgumentProviders.add(objects.newInstance<AcpComponentArguments>().apply { coordinates.set(acpComponents) })
}
