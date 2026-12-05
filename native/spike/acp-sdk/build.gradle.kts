import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentSelector
import org.gradle.api.artifacts.result.ResolvedDependencyResult

plugins { id("oc.kmp.library") }

kotlin {
    sourceSets.commonMain.dependencies {
        implementation("com.agentclientprotocol:acp-model:0.35.0")
        implementation("com.agentclientprotocol:acp-ktor-client:0.35.0")
    }
}

// A constraint adds no dependency edge: it only selects the app's Ktor pin for the Ktor the SDK already brings.
dependencies {
    constraints {
        // :core:net pins both modules the SDK brings; constraining only core left websockets at the SDK's 3.1.3.
        listOf("io.ktor:ktor-client-core", "io.ktor:ktor-client-websockets").forEach { module ->
            add("commonMainImplementation", module) {
                version { strictly(libs.versions.ktor.get()) }
                because("The spike resolves the SDK on the app's Ktor pin.")
            }
        }
    }
}

abstract class AcpComponentArguments : CommandLineArgumentProvider {
    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Input
    abstract val dependencyVersions: ListProperty<String>

    @get:Input
    abstract val ktorRuntime: ListProperty<String>

    @get:Input
    abstract val sdkDependencies: ListProperty<String>

    @get:Classpath
    abstract val sdkJars: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val poms: ConfigurableFileCollection

    override fun asArguments() = listOf(
        "-Dacp.spike.components=${coordinates.get().joinToString(",")}",
        "-Dacp.spike.versions=${dependencyVersions.get().joinToString(",")}",
        "-Dacp.spike.ktor=${ktorRuntime.get().joinToString(",")}",
        "-Dacp.spike.sdkDeps=${sdkDependencies.get().joinToString(",")}",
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
val ktorRuntimeComponents = desktopRuntime.incoming.resolutionResult.rootComponent.map { root ->
    val visited = mutableSetOf(root.id)
    val pending = ArrayDeque(listOf(root))
    val ktor = sortedSetOf<String>()
    while (pending.isNotEmpty()) {
        val component = pending.removeFirst()
        val id = component.id as? ModuleComponentIdentifier
        if (id?.group == "io.ktor") ktor.add("${id.module}:${id.version}")
        component.dependencies.filterIsInstance<ResolvedDependencyResult>()
            .filter { visited.add(it.selected.id) }
            .forEach { pending.add(it.selected) }
    }
    ktor.toList()
}
val sdkDirectDependencies = desktopRuntime.incoming.resolutionResult.rootComponent.map { root ->
    val sdk = root.dependencies.filterIsInstance<ResolvedDependencyResult>()
        .map { it.selected }
        .filter { (it.id as? ModuleComponentIdentifier)?.group == "com.agentclientprotocol" }
    sdk.flatMap { component ->
        val from = (component.id as ModuleComponentIdentifier).module
        component.dependencies.filterIsInstance<ResolvedDependencyResult>()
            .mapNotNull { it.selected.id as? ModuleComponentIdentifier }
            .map { "$from -> ${it.group}:${it.module}:${it.version}" }
    }.sorted()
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
        ktorRuntime.set(ktorRuntimeComponents)
        sdkDependencies.set(sdkDirectDependencies)
        sdkJars.from(acpJars)
        poms.from(sdkPoms.incoming.artifactView { isLenient = true }.files)
    })
}
