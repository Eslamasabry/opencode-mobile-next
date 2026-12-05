import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentSelector
import org.gradle.api.artifacts.result.ResolvedDependencyResult

plugins { id("oc.kmp.library") }

kotlin {
    sourceSets.commonMain.dependencies {
        // The app's Ktor pin, spelled as :core:net spells it (the module rules forbid depending on :core:net);
        // without it the SDK's own Ktor request wins.
        implementation("io.ktor:ktor-client-core:${libs.versions.ktor.get()}")
        implementation("com.agentclientprotocol:acp-model:0.35.0")
        implementation("com.agentclientprotocol:acp-ktor-client:0.35.0")
    }
}

abstract class AcpComponentArguments : CommandLineArgumentProvider {
    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Input
    abstract val dependencyVersions: ListProperty<String>

    @get:Classpath
    abstract val sdkJars: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val poms: ConfigurableFileCollection

    override fun asArguments() = listOf(
        "-Dacp.spike.components=${coordinates.get().joinToString(",")}",
        "-Dacp.spike.versions=${dependencyVersions.get().joinToString(",")}",
        "-Dacp.spike.jars=${sdkJars.asPath}",
        "-Dacp.spike.poms=${poms.asPath}",
    )
}

val desktopRuntime = configurations.getByName("desktopTestRuntimeClasspath")
val acpComponents = desktopRuntime.incoming.resolutionResult.rootComponent.map { root ->
    root.dependencies.filterIsInstance<ResolvedDependencyResult>()
        .mapNotNull { it.selected.id as? ModuleComponentIdentifier }
        .filter { it.group == "com.agentclientprotocol" }
        .map { "${it.module}:${it.version}" }
        .sorted()
}
val acpDependencyVersions = desktopRuntime.incoming.resolutionResult.rootComponent.map { root ->
    val visited = mutableSetOf(root.id)
    val pending = ArrayDeque(listOf(root))
    val versions = sortedSetOf<String>()
    while (pending.isNotEmpty()) {
        val component = pending.removeFirst()
        val from = component.id as? ModuleComponentIdentifier
        for (edge in component.dependencies.filterIsInstance<ResolvedDependencyResult>()) {
            if (visited.add(edge.selected.id)) pending.add(edge.selected)
            val requested = edge.requested as? ModuleComponentSelector
            if (from?.group != "com.agentclientprotocol" || requested == null) continue
            val chosen = edge.selected.id as? ModuleComponentIdentifier
            val relevant = requested.group == "io.ktor" ||
                requested.module.startsWith("kotlinx-serialization") || requested.module == "kotlin-stdlib"
            if (relevant && chosen != null) {
                versions.add("${from.module} -> ${requested.module} ${requested.version} -> ${chosen.version}")
            }
        }
    }
    versions.toList()
}
val acpJars = desktopRuntime.incoming.artifactView {
    componentFilter { it is ModuleComponentIdentifier && it.group == "com.agentclientprotocol" }
}.files
val sdkPoms = configurations.detachedConfiguration(
    dependencies.create("com.agentclientprotocol:acp-model:0.35.0@pom"),
    dependencies.create("com.agentclientprotocol:acp-ktor-client:0.35.0@pom"),
).apply { isTransitive = false }

tasks.named<Test>("desktopTest") {
    jvmArgumentProviders.add(objects.newInstance<AcpComponentArguments>().apply {
        coordinates.set(acpComponents)
        dependencyVersions.set(acpDependencyVersions)
        sdkJars.from(acpJars)
        poms.from(sdkPoms.incoming.artifactView { isLenient = true }.files)
    })
}
